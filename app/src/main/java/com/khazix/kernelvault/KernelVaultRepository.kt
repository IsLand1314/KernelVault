package com.khazix.kernelvault

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.security.GeneralSecurityException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.security.DigestInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

data class ModelStatus(
    val status: String,
    val title: String,
    val detail: String,
    val modelRootPath: String,
    val configPath: String,
    val runtimeSummary: String,
    val checkMode: String = "config_only",
    val sampleDisplayName: String = "",
    val sampleMimeType: String = "",
    val sampleSummary: String = "",
    val sampleSource: String = "",
    val loadDurationMs: Long = 0L,
    val inferenceDurationMs: Long = 0L,
    val checkedAt: Long = 0L,
)

data class VaultAsset(
    val id: Long,
    val displayName: String,
    val uri: String,
    val mimeType: String,
    val sizeBytes: Long,
    val tags: List<String>,
    val privacy: String,
    val summary: String,
    val reviewed: Boolean = false,
    val source: String = "mediastore",
    val indexedAt: Long = 0L,
    val assetHash: String = "",
    val localPath: String = "",
    val analysisSource: String = "",
    val analysisRuntime: String = "",
    val analyzedAt: Long = 0L,
    val matchReason: String = "",
    val aiTags: List<String> = emptyList(),
    val userTags: List<String> = emptyList(),
    val userPrivacy: String = "",
    val userNote: String = "",
    val userSummary: String = "",
    val tagCategories: Map<String, List<String>> = emptyMap(),
    val existsState: String = "present",
    val lastSeenAt: Long = 0L,
    val sourceId: String = "",
    val documentId: String = "",
) {
    val effectiveSummary: String
        get() = userSummary.ifBlank { summary }

    val visibleTags: List<String>
        get() = (userTags + aiTags)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
}

data class VaultStats(
    val total: Int = 0,
    val highRisk: Int = 0,
    val mediumRisk: Int = 0,
    val reviewed: Int = 0,
    val duplicateAssets: Int = 0,
    val lastScanNote: String = "No scan has run yet.",
)

data class ScannerState(
    val status: String = "idle",
    val queued: Int = 0,
    val processed: Int = 0,
    val total: Int = 0,
    val currentItem: String = "",
    val retryCount: Int = 0,
    val updatedAt: Long = 0L,
)

data class BackgroundMaintenanceState(
    val status: String = "idle",
    val stageTitle: String = "",
    val detail: String = "",
    val processed: Int = 0,
    val total: Int = 0,
    val currentItem: String = "",
    val pendingAi: Int = 0,
    val updatedAt: Long = 0L,
)

data class ScanSourceStatus(
    val id: String,
    val label: String,
    val type: String,
    val permissionMode: String,
    val status: String,
    val detail: String,
    val uri: String = "",
    val assetCount: Int = 0,
    val lastScanAt: Long = 0L,
)

data class BackgroundMaintenanceSettings(
    val enabled: Boolean = false,
    val chargingOnly: Boolean = true,
    val wifiOnly: Boolean = false,
    val idleOnly: Boolean = true,
    val batteryNotLow: Boolean = true,
    val storageNotLow: Boolean = true,
    val paused: Boolean = false,
    val stopped: Boolean = false,
)

class KernelVaultRepository(context: Context) {
    private val appContext = context.applicationContext
    private val db = VaultDb(appContext)
    private val modelRootDir = File(appContext.filesDir, "mnn_models/qwen-vl-kernelvault")
    private val modelConfigFile = File(modelRootDir, "qwen-vl/config.json")
    private val templateConfigFile = File(modelRootDir, "config.template.json")
    private val embeddingModelConfigFile = File(appContext.filesDir, "mnn_models/kernelvault-embedding/config.json")
    private val assetCacheDir = File(appContext.filesDir, "kernelvault_asset_cache")
    private val hnswIndexDir = File(appContext.filesDir, "kernelvault_hnsw")
    private val prefs = appContext.getSharedPreferences("kernelvault_scanner", Context.MODE_PRIVATE)
    private val remoteAiNativeClient = RemoteAiNativeClient(appContext)
    init {
        runCatching { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(appContext) }
    }
    private val localEmbeddingProvider: LocalEmbeddingProvider = createLocalEmbeddingProvider()
    private val legacyEmbeddingProvider = HashEmbeddingProvider()
    private val assetSortBackfillLock = Any()
    @Volatile
    private var assetSortBackfillAttempted: Boolean = false
    private val foregroundWriteLock = Any()
    private val tagSchemaMigrationLock = Any()
    @Volatile
    private var tagSchemaMigrationAttempted: Boolean = false
    @Volatile
    private var tagSchemaMigrationRunning: Boolean = false
    private val hnswCacheLock = Any()
    // Lazily loaded per-model HNSW graph: modelId -> in-memory index (null = tried, none on disk).
    private val hnswCache = HashMap<String, KernelVaultHnsw?>()
    private val nativeVisionExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "KernelVaultNativeVision").apply { isDaemon = true }
    }
    @Volatile
    private var nativeVisionDisabledUntilElapsed: Long = 0L
    @Volatile
    private var nativeVisionInFlight: Future<String>? = null

    private inline fun <T> readDb(block: (SQLiteDatabase) -> T): T = block(db.readableDatabase)

    private inline fun <T> writeDb(block: (SQLiteDatabase) -> T): T = block(db.writableDatabase)

    private fun ensureAssetSortTimestampsBackfilled() {
        if (assetSortBackfillAttempted) return
        synchronized(assetSortBackfillLock) {
            if (assetSortBackfillAttempted) return
            val existingRows = readDb { readable ->
                readable.rawQuery(
                    """
                    SELECT media_id, last_seen_at
                    FROM assets
                    WHERE exists_state = 'present'
                      AND source = 'mediastore'
                    """.trimIndent(),
                    emptyArray(),
                ).use { cursor ->
                    buildMap {
                        while (cursor.moveToNext()) {
                            put(cursor.getLong(0), cursor.getLongOrZero(1))
                        }
                    }
                }
            }
            if (existingRows.isEmpty()) {
                assetSortBackfillAttempted = true
                return
            }
            val updates = linkedMapOf<Long, Long>()
            val collection = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
            )
            existingRows.keys.chunked(400).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                appContext.contentResolver.query(
                    collection,
                    projection,
                    "${MediaStore.Files.FileColumns._ID} IN ($placeholders)",
                    chunk.map { it.toString() }.toTypedArray(),
                    null,
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val modifiedColumn = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                    while (cursor.moveToNext()) {
                        val mediaId = cursor.getLong(idColumn)
                        val modifiedSeconds = if (modifiedColumn >= 0) cursor.getLong(modifiedColumn) else 0L
                        if (modifiedSeconds > 0L) {
                            val modifiedAt = modifiedSeconds * 1000L
                            if (existingRows[mediaId] != modifiedAt) {
                                updates[mediaId] = modifiedAt
                            }
                        }
                    }
                }
            }
            if (updates.isNotEmpty()) {
                writeDb { writable ->
                    writable.beginTransaction()
                    try {
                        updates.forEach { (mediaId, lastSeenAt) ->
                            writable.execSQL(
                                """
                                UPDATE assets
                                SET last_seen_at = ?
                                WHERE media_id = ?
                                """.trimIndent(),
                                arrayOf<Any>(lastSeenAt, mediaId),
                            )
                        }
                        writable.setTransactionSuccessful()
                    } finally {
                        writable.endTransaction()
                    }
                }
                Log.i(TAG, "Synced last_seen_at for ${updates.size}/${existingRows.size} indexed assets.")
            }
            assetSortBackfillAttempted = true
        }
    }

    private fun assetDisplayOrderSql(alias: String = ""): String {
        val prefix = if (alias.isBlank()) "" else "$alias."
        return """
            COALESCE(
                NULLIF(${prefix}last_seen_at, 0),
                NULLIF(${prefix}indexed_at, 0),
                NULLIF(${prefix}analyzed_at, 0),
                ${prefix}updated_at
            ) DESC,
            ${prefix}media_id DESC
        """.trimIndent()
    }

    private fun createLocalEmbeddingProvider(): LocalEmbeddingProvider {
        embeddingModelConfigFile.parentFile?.mkdirs()
        val nativeProvider = MnnEmbeddingProvider(embeddingModelConfigFile)
        return if (nativeProvider.isReady) nativeProvider else HashEmbeddingProvider()
    }

    private fun hasCompleteVisionModelFilesOnly(): Boolean {
        val root = modelConfigFile.parentFile ?: return false
        return modelConfigFile.exists() &&
            listOf("llm.mnn", "llm.mnn.weight", "visual.mnn", "visual.mnn.weight", "llm_config.json", "tokenizer.txt")
                .all { File(root, it).exists() }
    }

    private fun hasCompleteVisionModelFiles(): Boolean {
        return hasCompleteVisionModelFilesOnly()
    }

    fun inspectModel(): ModelStatus {
        ensureModelTemplate()
        val checkedAt = System.currentTimeMillis()
        val payload = runCatching {
            JSONObject(
                KernelVaultNativeBridge.inspectModel(
                    configPath = modelConfigFile.absolutePath,
                    modelRootPath = modelRootDir.absolutePath,
                ),
            )
        }.getOrElse {
            JSONObject()
                .put("status", "error")
                .put("detail", it.message ?: "native inspect failed")
                .put("modelRootPath", modelRootDir.absolutePath)
                .put("configPath", modelConfigFile.absolutePath)
        }
        val status = payload.optString("status", "missing")
        return ModelStatus(
            status = status,
            title = when (status) {
                "ready" -> "MNN Ready"
                "version_mismatch" -> "Model config needs review"
                "native_unavailable" -> "Native bridge unavailable"
                else -> "Model Missing"
            },
            detail = payload.optString("detail").ifBlank { KernelVaultNativeBridge.runtimeSummary() },
            modelRootPath = payload.optString("modelRootPath", modelRootDir.absolutePath),
            configPath = payload.optString("configPath", modelConfigFile.absolutePath),
            runtimeSummary = payload.optString("runtimeSummary").ifBlank { KernelVaultNativeBridge.runtimeSummary() },
            checkMode = "config_only",
            checkedAt = checkedAt,
        )
    }

    fun probeModel(): ModelStatus {
        ensureModelTemplate()
        val checkedAt = System.currentTimeMillis()
        val loadStartedAt = SystemClock.elapsedRealtime()
        val inspected = inspectModel()
        val loadMs = SystemClock.elapsedRealtime() - loadStartedAt
        if (inspected.status != "ready") {
            val blocked = inspected.copy(
                detail = "真实探测未启动：${inspected.detail}",
                runtimeSummary = "本地运行时未就绪",
                checkMode = "probe_blocked",
                loadDurationMs = loadMs,
                checkedAt = checkedAt,
            )
            KernelVaultNotifications.showModelProbeStatus(appContext, "识别检查未通过", blocked.detail, success = false)
            return blocked
        }
        val sample = findProbeAssetForLiveCheck()
        if (sample == null) {
            val noSample = inspected.copy(
                status = "ready_no_sample",
                title = "运行时可用，等待真实样本",
                detail = "已完成本地运行时检查，但当前没有可用于真实探测的图片或文档样本。请先执行一次“整理手机资料”。",
                runtimeSummary = "运行时可用，暂无真实样本",
                checkMode = "probe_no_sample",
                loadDurationMs = loadMs,
                checkedAt = checkedAt,
            )
            KernelVaultNotifications.showModelProbeStatus(appContext, noSample.title, noSample.detail, success = false)
            return noSample
        }
        val cacheStartedAt = SystemClock.elapsedRealtime()
        val cached = cacheAssetForAnalysis(sample)
        val cacheMs = SystemClock.elapsedRealtime() - cacheStartedAt
        if (cached.localPath.isBlank()) {
            val cacheFailed = inspected.copy(
                status = "degraded",
                title = "样本缓存失败",
                detail = "已找到样本 ${sample.displayName.ifBlank { sample.uri }}，但暂时无法把它缓存为模型可读取的本地文件。",
                runtimeSummary = "运行时可用，样本缓存失败",
                checkMode = "probe_cache_failed",
                sampleDisplayName = sample.displayName,
                sampleMimeType = sample.mimeType,
                loadDurationMs = loadMs,
                checkedAt = checkedAt,
            )
            KernelVaultNotifications.showModelProbeStatus(appContext, cacheFailed.title, cacheFailed.detail, success = false)
            return cacheFailed
        }
        val inferenceStartedAt = SystemClock.elapsedRealtime()
        val analysis = analyze(sample.displayName, sample.mimeType, sample.sizeBytes, sample.uri, cached.localPath)
        val inferenceMs = SystemClock.elapsedRealtime() - inferenceStartedAt
        val realInference = analysis.source == "mnn_vlm" || analysis.source == "mnn_repaired"
        val result = inspected.copy(
            status = if (realInference) "ready" else "degraded",
            title = if (realInference) "真实识别已验证" else "识别结果需要复核",
            detail = buildString {
                append("样本：")
                append(sample.displayName.ifBlank { sample.uri })
                append("；加载 ")
                append(loadMs)
                append("ms，缓存 ")
                append(cacheMs)
                append("ms，推理 ")
                append(inferenceMs)
                append("ms。")
                if (analysis.summary.isNotBlank()) {
                    append(" 输出：")
                    append(analysis.summary.take(120))
                }
            },
            runtimeSummary = if (realInference) {
                "真实探测 ${inferenceMs}ms"
            } else {
                "探测完成，但结果回退为${analysisSourceSummary(analysis.source)}"
            },
            checkMode = "live_sample",
            sampleDisplayName = sample.displayName,
            sampleMimeType = sample.mimeType,
            sampleSummary = analysis.summary.take(180),
            sampleSource = analysis.source,
            loadDurationMs = loadMs,
            inferenceDurationMs = inferenceMs,
            checkedAt = checkedAt,
        )
        KernelVaultNotifications.showModelProbeStatus(appContext, result.title, result.detail, success = realInference)
        return result
    }

    fun stats(): VaultStats = readDb { readable ->
        val total = readable.count("SELECT COUNT(*) FROM assets WHERE exists_state = 'present'")
        val high = readable.count("SELECT COUNT(*) FROM assets WHERE exists_state = 'present' AND COALESCE(NULLIF(user_privacy, ''), privacy) = 'HIGH'")
        val medium = readable.count("SELECT COUNT(*) FROM assets WHERE exists_state = 'present' AND COALESCE(NULLIF(user_privacy, ''), privacy) = 'MEDIUM'")
        val reviewed = readable.count("SELECT COUNT(*) FROM assets WHERE exists_state = 'present' AND reviewed = 1")
        val duplicates = readable.count(
            """
            SELECT COALESCE(SUM(cnt - 1), 0)
            FROM (
                SELECT COUNT(*) AS cnt
                FROM assets
                WHERE exists_state = 'present' AND asset_hash != ''
                GROUP BY asset_hash
                HAVING cnt > 1
            )
            """.trimIndent(),
        )
        VaultStats(
            total = total,
            highRisk = high,
            mediumRisk = medium,
            reviewed = reviewed,
            duplicateAssets = duplicates,
            lastScanNote = if (total == 0) "Ready to scan MediaStore." else "Indexed $total local assets.",
        )
    }

    fun scannerState(): ScannerState {
        val state = ScannerState(
            status = prefs.getString(KEY_SCAN_STATUS, "idle").orEmpty(),
            queued = prefs.getInt(KEY_SCAN_QUEUED, 0),
            processed = prefs.getInt(KEY_SCAN_PROCESSED, 0),
            total = prefs.getInt(KEY_SCAN_TOTAL, 0),
            currentItem = prefs.getString(KEY_SCAN_CURRENT_ITEM, "").orEmpty(),
            retryCount = prefs.getInt(KEY_SCAN_RETRY_COUNT, 0),
            updatedAt = prefs.getLong(KEY_SCAN_UPDATED_AT, 0L),
        )
        return normalizeScannerState(state)
    }

    fun maintenanceState(): BackgroundMaintenanceState {
        val state = BackgroundMaintenanceState(
            status = prefs.getString(KEY_MAINTENANCE_STATUS, "idle").orEmpty(),
            stageTitle = prefs.getString(KEY_MAINTENANCE_STAGE_TITLE, "").orEmpty(),
            detail = prefs.getString(KEY_MAINTENANCE_DETAIL, "").orEmpty(),
            processed = prefs.getInt(KEY_MAINTENANCE_PROCESSED, 0),
            total = prefs.getInt(KEY_MAINTENANCE_TOTAL, 0),
            currentItem = prefs.getString(KEY_MAINTENANCE_CURRENT_ITEM, "").orEmpty(),
            pendingAi = pendingDeepAnalysisCount(),
            updatedAt = prefs.getLong(KEY_MAINTENANCE_UPDATED_AT, 0L),
        )
        return normalizeMaintenanceState(state)
    }

    fun sourceStatuses(hasMediaGrant: Boolean, hasBroadFileAccess: Boolean): List<ScanSourceStatus> {
        val persisted = readDb { readable ->
            readable.rawQuery(
                """
                SELECT source_id, label, kind, uri, permission_mode, status, last_scan_at, asset_count, detail
                FROM scan_sources
                ORDER BY
                    CASE kind WHEN 'media' THEN 0 WHEN 'saf_tree' THEN 1 ELSE 2 END,
                    updated_at DESC
                """.trimIndent(),
                emptyArray(),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            ScanSourceStatus(
                                id = cursor.getString(0),
                                label = cursor.getString(1),
                                type = cursor.getString(2),
                                uri = cursor.getString(3),
                                permissionMode = cursor.getString(4),
                                status = cursor.getString(5),
                                lastScanAt = cursor.getLong(6),
                                assetCount = cursor.getInt(7),
                                detail = cursor.getString(8),
                            ),
                        )
                    }
                }
            }
        }
        val mediaStatus = ScanSourceStatus(
            id = "media_store",
            label = "相册 / 视频 / 音频",
            type = "media",
            permissionMode = "MediaStore",
            status = if (hasMediaGrant) "granted" else "needs_permission",
            detail = if (hasMediaGrant) {
                "当前只能看到系统授权给 KernelVault 的媒体集合；Android 13/14 可能只是部分照片。"
            } else {
                "需要媒体权限后才能整理相册、视频和音频。"
            },
            assetCount = countAssetsBySource("mediastore"),
            lastScanAt = scannerState().updatedAt,
        )
        val safRestriction = "Android 会禁止授权存储根目录和 Download 根目录；如需补扫，请在系统窗口进入具体子目录后确认。"
        val templates = if (hasBroadFileAccess) {
            listOf(
                ScanSourceStatus("downloads_managed", "下载目录", "managed_scope", "整理流程自动覆盖", "granted", "已拿到“管理所有文件”后，下载里的常见文档、压缩包和媒体会随“整理手机资料”一体化纳入；只有特殊子目录漏扫时才需要再手动补授权。"),
                ScanSourceStatus("documents_managed", "文档目录", "managed_scope", "整理流程自动覆盖", "granted", "已拿到“管理所有文件”后，PDF、合同、Office 和常见资料会随“整理手机资料”自动纳入；不需要普通用户自己去找路径。"),
                ScanSourceStatus("wechat_managed", "微信文件目录", "managed_scope", "整理流程自动覆盖", "granted", "已拿到“管理所有文件”后，系统可见的微信保存图片、视频和常见文件会随统一整理流程自动纳入；只有系统媒体库看不到的特殊子目录才需要补授权。"),
            )
        } else {
            listOf(
                ScanSourceStatus("downloads_template", "下载目录", "saf_tree_template", "系统授权窗口", "not_granted", "高级补扫下载子目录。普通用户优先使用首页“整理手机资料”广泛权限。$safRestriction"),
                ScanSourceStatus("documents_template", "文档目录", "saf_tree_template", "系统授权窗口", "not_granted", "适合补扫 PDF、合同、工作资料所在子目录。普通用户优先使用首页“整理手机资料”广泛权限。$safRestriction"),
                ScanSourceStatus("wechat_template", "微信文件目录", "saf_tree_template", "系统授权窗口", "not_granted", "微信文件路径因机型而异；如未开启广泛权限，才建议按需补授权具体子目录。$safRestriction"),
            )
        }
        val savedIds = persisted.mapTo(mutableSetOf()) { it.id }
        val grantedSafLabels = persisted
            .filter { it.type == "saf_tree" }
            .mapTo(mutableSetOf()) { it.label }
        val remainingTemplates = templates.filterNot { source ->
            source.id in savedIds || (source.type == "saf_tree_template" && source.label in grantedSafLabels)
        }
        return listOf(mediaStatus) + persisted + remainingTemplates
    }

    fun registerSafTree(uri: Uri, requestedLabel: String? = null): VaultStats {
        appContext.contentResolver.takePersistableTreeReadPermissionIfPossible(uri)
        val now = System.currentTimeMillis()
        val sourceId = "saf_tree_${sha256Text(uri.toString()).take(16)}"
        val label = requestedLabel
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment
            ?.substringAfterLast(':')
            ?.ifBlank { uri.lastPathSegment.orEmpty() }
            ?.takeIf { it.isNotBlank() }
            ?: "已授权目录"
        writeDb { writable ->
            writable.beginTransaction()
            try {
                writable.execSQL(
                    """
                    INSERT OR REPLACE INTO scan_sources(
                        source_id, label, kind, uri, permission_mode, status, last_scan_at,
                        asset_count, detail, created_at, updated_at
                    ) VALUES (
                        ?, ?, 'saf_tree', ?, 'SAF 目录授权', 'granted', 0,
                        COALESCE((SELECT asset_count FROM scan_sources WHERE source_id = ?), 0),
                        '已记录目录授权；下一步接入 DocumentFile 递归扫描和失效检测。',
                        COALESCE((SELECT created_at FROM scan_sources WHERE source_id = ?), ?), ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(sourceId, label, uri.toString(), sourceId, sourceId, now, now),
                )
                writable.execSQL(
                    """
                    INSERT OR REPLACE INTO source_directories(
                        directory_id, source_id, tree_uri, display_name, status,
                        asset_count, missing_count, last_seen_at, created_at, updated_at
                    ) VALUES (
                        ?, ?, ?, ?, 'granted',
                        COALESCE((SELECT asset_count FROM source_directories WHERE directory_id = ?), 0),
                        COALESCE((SELECT missing_count FROM source_directories WHERE directory_id = ?), 0),
                        ?, COALESCE((SELECT created_at FROM source_directories WHERE directory_id = ?), ?), ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(sourceId, sourceId, uri.toString(), label, sourceId, sourceId, now, sourceId, now, now),
                )
                writable.setTransactionSuccessful()
            } finally {
                writable.endTransaction()
            }
        }
        val scanned = scanSafTree(sourceId = sourceId, treeUri = uri, label = label)
        return stats().copy(lastScanNote = "已授权并扫描目录：$label，纳入 $scanned 个文件索引。")
    }

    fun maintenanceSettings(): BackgroundMaintenanceSettings {
        return BackgroundMaintenanceSettings(
            enabled = prefs.getBoolean(KEY_MAINTENANCE_ENABLED, false),
            chargingOnly = prefs.getBoolean(KEY_MAINTENANCE_CHARGING_ONLY, true),
            wifiOnly = prefs.getBoolean(KEY_MAINTENANCE_WIFI_ONLY, false),
            idleOnly = prefs.getBoolean(KEY_MAINTENANCE_IDLE_ONLY, true),
            batteryNotLow = prefs.getBoolean(KEY_MAINTENANCE_BATTERY_NOT_LOW, true),
            storageNotLow = prefs.getBoolean(KEY_MAINTENANCE_STORAGE_NOT_LOW, true),
            paused = prefs.getBoolean(KEY_MAINTENANCE_PAUSED, false),
            stopped = prefs.getBoolean(KEY_MAINTENANCE_STOPPED, false),
        )
    }

    fun updateMaintenanceSettings(settings: BackgroundMaintenanceSettings): VaultStats {
        saveMaintenanceSettings(settings)
        val note = when {
            settings.stopped -> {
                WorkManager.getInstance(appContext).cancelUniqueWork(BACKGROUND_WORK_NAME)
                updateMaintenanceState(
                    status = "stopped",
                    stageTitle = "后台维护已停止",
                    detail = "已停止自动一致性检查和后台 AI 分析；现在只会在你手动整理时更新索引。",
                    processed = 0,
                    total = 0,
                    currentItem = "",
                )
                "后台维护已彻底停止；只有手动点击同步才会检查索引。"
            }
            settings.paused -> {
                WorkManager.getInstance(appContext).cancelUniqueWork(BACKGROUND_WORK_NAME)
                updateMaintenanceState(
                    status = "paused",
                    stageTitle = "后台维护已暂停",
                    detail = "自动维护已暂停；不会继续跑一致性检查或分批 AI 深度分析。",
                    processed = 0,
                    total = 0,
                    currentItem = "",
                )
                "后台维护已暂停；现有索引不会被自动改动。"
            }
            settings.enabled -> {
                if (prefs.getBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false)) {
                    updateMaintenanceState(
                        status = "waiting_foreground",
                        stageTitle = "等待前台整理完成",
                        detail = "当前正在进行手动整理；后台 AI 分析会等这轮结束后再继续排队。",
                        processed = 0,
                        total = 0,
                        currentItem = "",
                    )
                    "后台维护已暂缓；会等当前手动整理结束后再继续。"
                } else {
                    enqueueBackgroundMaintenance(settings)
                    updateMaintenanceState(
                        status = "queued",
                        stageTitle = "等待系统触发后台维护",
                        detail = maintenanceConstraintSummary(settings),
                        processed = 0,
                        total = 0,
                        currentItem = "",
                    )
                    maintenanceEnabledNote(settings)
                }
            }
            else -> {
                updateMaintenanceState(
                    status = "idle",
                    stageTitle = "后台维护未开启",
                    detail = "当前只会在你手动点击“整理手机资料”时更新索引。",
                    processed = 0,
                    total = 0,
                    currentItem = "",
                )
                "后台维护未开启；当前只做手动整理。"
            }
        }
        return stats().copy(lastScanNote = note)
    }

    private fun saveMaintenanceSettings(settings: BackgroundMaintenanceSettings) {
        prefs.edit()
            .putBoolean(KEY_MAINTENANCE_ENABLED, settings.enabled)
            .putBoolean(KEY_MAINTENANCE_CHARGING_ONLY, settings.chargingOnly)
            .putBoolean(KEY_MAINTENANCE_WIFI_ONLY, settings.wifiOnly)
            .putBoolean(KEY_MAINTENANCE_IDLE_ONLY, settings.idleOnly)
            .putBoolean(KEY_MAINTENANCE_BATTERY_NOT_LOW, settings.batteryNotLow)
            .putBoolean(KEY_MAINTENANCE_STORAGE_NOT_LOW, settings.storageNotLow)
            .putBoolean(KEY_MAINTENANCE_PAUSED, settings.paused)
            .putBoolean(KEY_MAINTENANCE_STOPPED, settings.stopped)
            .apply()
    }

    private fun maintenanceConstraintSummary(settings: BackgroundMaintenanceSettings): String {
        val constraints = maintenanceConstraintLabels(settings)
        return if (constraints.isEmpty()) {
            "后台维护已入队；系统允许时会直接执行一致性检查和分批 AI 分析。"
        } else {
            "后台维护已入队；需满足 ${constraints.joinToString("、")} 后，系统才会继续跑一致性检查和分批 AI 分析。"
        }
    }

    private fun maintenanceEnabledNote(settings: BackgroundMaintenanceSettings): String {
        return if (settings.idleOnly) {
            "后台维护已开启；低功耗维护会优先选择较低打扰时机，不再强依赖系统 device idle。"
        } else {
            "后台维护已开启；后续会按当前约束继续执行一致性检查和分批 AI 分析。"
        }
    }

    private fun maintenanceConstraintLabels(settings: BackgroundMaintenanceSettings): List<String> {
        return buildList {
            if (settings.chargingOnly) add("充电")
            if (settings.idleOnly) add("低功耗时机")
            if (settings.wifiOnly) add("Wi-Fi")
            if (settings.batteryNotLow) add("电量不低")
            if (settings.storageNotLow) add("存储不低")
        }
    }

    fun recentAssets(limit: Int? = 20, filter: AssetFilter = AssetFilter.All): List<VaultAsset> {
        ensureAssetSortTimestampsBackfilled()
        triggerTagSchemaMigrationIfNeeded()
        val where = filter.whereClause()
        val limitClause = if (limit != null) "LIMIT ?" else ""
        val args = limit?.let { arrayOf(it.toString()) } ?: emptyArray()
        return readDb { readable ->
            readable.rawQuery(
                """
                SELECT media_id, display_name, uri, mime_type, size_bytes, tags, ai_visible_tags, privacy, summary,
                       reviewed, source, indexed_at, asset_hash, local_path,
                       analysis_source, analysis_runtime, analyzed_at, '',
                       user_tags, user_privacy, user_note, exists_state, last_seen_at, source_id, document_id,
                       user_summary, tag_categories
                 FROM assets
                 $where
                 ORDER BY ${assetDisplayOrderSql()}
                 $limitClause
                 """.trimIndent(),
                 args,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.toVaultAsset())
                }
            }
        }
    }

    fun assetById(mediaId: Long): VaultAsset? {
        triggerTagSchemaMigrationIfNeeded()
        return readDb { readable ->
            readable.rawQuery(
                """
                SELECT media_id, display_name, uri, mime_type, size_bytes, tags, ai_visible_tags, privacy, summary,
                       reviewed, source, indexed_at, asset_hash, local_path,
                       analysis_source, analysis_runtime, analyzed_at, '',
                       user_tags, user_privacy, user_note, exists_state, last_seen_at, source_id, document_id,
                       user_summary, tag_categories
                 FROM assets
                 WHERE media_id = ? AND exists_state = 'present'
                 LIMIT 1
                 """.trimIndent(),
                arrayOf(mediaId.toString()),
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.toVaultAsset() else null
            }
        }
    }

    fun search(query: String): List<VaultAsset> {
        ensureAssetSortTimestampsBackfilled()
        triggerTagSchemaMigrationIfNeeded()
        val normalized = query.trim()
        if (normalized.isBlank()) return recentAssets(limit = null)
        return readDb { readable ->
            val fts = if (db.hasFts) {
                runCatching {
                    readable.rawQuery(
                        """
                        SELECT a.media_id, a.display_name, a.uri, a.mime_type, a.size_bytes, a.tags, a.ai_visible_tags, a.privacy, a.summary,
                               a.reviewed, a.source, a.indexed_at, a.asset_hash, a.local_path,
                               a.analysis_source, a.analysis_runtime, a.analyzed_at, 'Matched local FTS index',
                               a.user_tags, a.user_privacy, a.user_note, a.exists_state, a.last_seen_at, a.source_id, a.document_id,
                               a.user_summary, a.tag_categories
                        FROM assets_fts
                          JOIN assets a ON a.media_id = assets_fts.rowid
                          WHERE assets_fts MATCH ?
                         ORDER BY ${assetDisplayOrderSql("a")}
                          LIMIT 30
                          """.trimIndent(),
                          arrayOf(normalized.toFtsQuery()),
                      ).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) add(cursor.toVaultAsset())
                        }
                    }
                }.getOrElse {
                    Log.w(TAG, "FTS query failed, falling back to LIKE", it)
                    emptyList()
                }
            } else {
                emptyList()
            }
            val decoratedFts = readable.decorateSearchResults(normalized, fts, SearchMatchSource.Fts)
            if (decoratedFts.isNotEmpty()) return@readDb decoratedFts

            val indexed = readable.searchByLocalIndexes(normalized)
            if (indexed.isNotEmpty()) return@readDb indexed

            val pattern = "%$normalized%"
            readable.rawQuery(
                """
                SELECT media_id, display_name, uri, mime_type, size_bytes, tags, ai_visible_tags, privacy, summary,
                       reviewed, source, indexed_at, asset_hash, local_path,
                       analysis_source, analysis_runtime, analyzed_at, 'Matched filename, tags, note, or summary',
                       user_tags, user_privacy, user_note, exists_state, last_seen_at, source_id, document_id,
                       user_summary, tag_categories
                  FROM assets
                  WHERE display_name LIKE ? OR tags LIKE ? OR summary LIKE ? OR user_tags LIKE ? OR user_note LIKE ?
                     OR user_summary LIKE ? OR tag_categories LIKE ?
                 ORDER BY ${assetDisplayOrderSql()}
                 LIMIT 30
                 """.trimIndent(),
                 arrayOf(pattern, pattern, pattern, pattern, pattern, pattern, pattern),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.toVaultAsset())
                }
            }.let { readable.decorateSearchResults(normalized, it, SearchMatchSource.Like) }
        }
    }

    fun highRiskQueue(limit: Int = 20): List<VaultAsset> {
        return recentAssets(limit = limit, filter = AssetFilter.HighUnreviewed)
    }

    fun updateManualEdits(
        mediaId: Long,
        userTags: List<String>,
        userPrivacy: String,
        userNote: String,
        userSummary: String = "",
        tagCategories: Map<String, List<String>> = emptyMap(),
    ): VaultStats {
        val cleanedCategories = tagCategories.cleanTagCategories()
        val cleanedTags = userTags.cleanVisibleTags().take(24)
        val normalizedPrivacy = normalizePrivacy(userPrivacy)
        writeDb { writable ->
            writable.beginTransaction()
            try {
                writable.execSQL(
                    """
                    UPDATE assets
                    SET user_tags = ?, user_privacy = ?, user_note = ?, user_summary = ?, tag_categories = ?, updated_at = ?
                    WHERE media_id = ?
                    """.trimIndent(),
                    arrayOf<Any>(
                        JSONArray(cleanedTags).toString(),
                        normalizedPrivacy,
                        userNote.trim().take(500),
                        userSummary.trim().take(280),
                        cleanedCategories.toJsonObject().toString(),
                        System.currentTimeMillis(),
                        mediaId,
                    ),
                )
                refreshSearchIndexes(writable, mediaId)
                writable.setTransactionSuccessful()
            } finally {
                writable.endTransaction()
            }
        }
        return stats().copy(lastScanNote = "已保存人工摘要、分类标签、风险等级和备注；AI 建议仍保留，可随时恢复。")
    }

    fun restoreAiSuggestion(mediaId: Long): VaultStats {
        writeDb { writable ->
            writable.beginTransaction()
            try {
                writable.execSQL(
                    """
                    UPDATE assets
                    SET user_tags = '[]', user_hidden_tags = '[]', user_privacy = '', user_note = '',
                        user_summary = '', tag_categories = '{}', updated_at = ?
                    WHERE media_id = ?
                    """.trimIndent(),
                    arrayOf<Any>(System.currentTimeMillis(), mediaId),
                )
                refreshSearchIndexes(writable, mediaId)
                writable.setTransactionSuccessful()
            } finally {
                writable.endTransaction()
            }
        }
        return stats().copy(lastScanNote = "已恢复为最近一次 AI 建议。")
    }

    fun markReviewed(mediaId: Long): VaultStats {
        writeDb { writable ->
            writable.execSQL("UPDATE assets SET reviewed = 1, updated_at = ? WHERE media_id = ?", arrayOf(System.currentTimeMillis(), mediaId))
        }
        return stats().copy(lastScanNote = "Marked one asset as reviewed.")
    }

    fun removeFromIndex(mediaId: Long): VaultStats {
        writeDb { writable ->
            writable.beginTransaction()
            try {
                if (db.hasFts) {
                    writable.execSQL("DELETE FROM assets_fts WHERE rowid = ?", arrayOf(mediaId))
                }
                writable.execSQL("DELETE FROM asset_terms WHERE asset_id = ?", arrayOf(mediaId))
                writable.execSQL("DELETE FROM asset_vectors WHERE asset_id = ?", arrayOf(mediaId))
                writable.execSQL("DELETE FROM assets WHERE media_id = ?", arrayOf(mediaId))
                writable.setTransactionSuccessful()
            } finally {
                writable.endTransaction()
            }
        }
        return stats().copy(lastScanNote = "Removed one asset from KernelVault index. Original file was not touched.")
    }

    fun pauseScanning(): VaultStats {
        prefs.edit().putBoolean(KEY_SCAN_PAUSED, true).apply()
        val current = scannerState()
        updateScanState(status = if (isForegroundScannerActive(current.status)) "pausing" else "paused")
        return stats().copy(lastScanNote = "已请求暂停整理，当前条目安全收尾后会进入“已暂停”。")
    }

    fun cancelScanning(): VaultStats {
        // Hard stop: writeAssets() breaks out of its loop and scanCommonAssets() resets the scanner
        // state back to idle, so the UI returns to the initial "整理手机资料" entry instead of a
        // paused/resume state.
        prefs.edit()
            .putBoolean(KEY_SCAN_CANCELLED, true)
            .putBoolean(KEY_SCAN_PAUSED, true)
            .apply()
        return stats().copy(lastScanNote = "已请求停止整理，当前条目安全收尾后会回到初始状态。")
    }

    fun endScanning(): VaultStats {
        // Paused/pausing -> back to the initial state. Already-analyzed assets stay in the DB
        // (INSERT OR REPLACE + COALESCE keeps results), so this only abandons the remaining queue.
        prefs.edit()
            .putBoolean(KEY_SCAN_CANCELLED, false)
            .putBoolean(KEY_SCAN_PAUSED, false)
            .apply()
        updateScanState(status = "idle", queued = 0, processed = 0, total = 0, currentItem = "")
        return stats().copy(lastScanNote = "已结束本次整理，已分析结果已保留，已回到初始状态。")
    }

    fun scanMedia(limit: Int = 80): VaultStats {
        ensureModelTemplate()
        val startedAt = SystemClock.elapsedRealtime()
        prefs.edit()
            .putBoolean(KEY_SCAN_PAUSED, false)
            .putBoolean(KEY_SCAN_CANCELLED, false)
            .putInt(KEY_SCAN_RETRY_COUNT, 0)
            .apply()
        updateScanState(status = "queued", queued = limit, processed = 0, total = limit, currentItem = "")
        val assets = runCatching {
            queryMedia(limit)
        }.getOrElse { throwable ->
            Log.e(TAG, "MediaStore scan failed", throwable)
            updateScanState(status = "failed_retry", retryCount = scannerState().retryCount + 1)
            return stats().copy(
                lastScanNote = "Scan failed: ${throwable.message ?: throwable::class.java.simpleName}",
            )
        }
        val queriedAt = SystemClock.elapsedRealtime()
        updateScanState(status = "scanning", queued = assets.size, processed = 0, total = assets.size)
        writeAssets(assets, deepAnalysisLimit = mediaAnalysisBudget(assets.size))
        val writtenAt = SystemClock.elapsedRealtime()
        val state = scannerState()
        val finalStatus = if (state.status == "paused") "paused" else "completed"
        updateScanState(status = finalStatus, queued = 0, currentItem = "")
        val scanned = state.processed.coerceAtLeast(assets.size.takeIf { finalStatus == "completed" } ?: state.processed)
        val note = "快速整理 $scanned 个本地媒体。查询 ${queriedAt - startedAt}ms，写入 ${writtenAt - queriedAt}ms。"
        Log.i(TAG, "Media scan finished: count=$scanned queryMs=${queriedAt - startedAt} writeMs=${writtenAt - queriedAt} totalMs=${writtenAt - startedAt}")
        return stats().copy(lastScanNote = note)
    }

    fun scanCommonAssets(
        limit: Int? = COMMON_ASSET_SCAN_LIMIT,
        includeDocuments: Boolean = false,
        scheduleDeepAnalysis: Boolean = true,
        publishScannerState: Boolean = true,
        resumeFromPaused: Boolean = false,
    ): VaultStats {
        ensureModelTemplate()
        val startedAt = SystemClock.elapsedRealtime()
        val fullScan = limit == null
        val queuedHint = limit ?: 0
        val previousState = if (publishScannerState) scannerState() else ScannerState()
        val resumeProcessedHint = if (resumeFromPaused && previousState.status == "paused") {
            previousState.processed.coerceAtLeast(0)
        } else {
            0
        }
        if (publishScannerState) {
            // Foreground scan: stop the WorkManager maintenance so two writers don't fight over the
            // same DB (the source of the "database is locked" failures and mid-scan list corruption).
            runCatching { WorkManager.getInstance(appContext).cancelUniqueWork(BACKGROUND_WORK_NAME) }
            prefs.edit().putBoolean(KEY_FOREGROUND_SCAN_ACTIVE, true).apply()
        }
        prefs.edit()
            .putBoolean(KEY_SCAN_PAUSED, false)
            .putBoolean(KEY_SCAN_CANCELLED, false)
            .putInt(KEY_SCAN_RETRY_COUNT, 0)
            .apply()
        if (publishScannerState && scheduleDeepAnalysis) {
            val backgroundSettings = maintenanceSettings().copy(enabled = true, paused = false, stopped = false)
            if (!backgroundSettings.enabled) {
                saveMaintenanceSettings(backgroundSettings)
            }
            updateMaintenanceState(
                status = "waiting_foreground",
                stageTitle = "等待前台整理完成",
                detail = "当前正在本机整理；这轮结束后会继续排队做后台 AI 深度分析。",
                processed = 0,
                total = 0,
                currentItem = "",
            )
        }
        if (publishScannerState) {
            updateScanState(
                status = "queued",
                queued = (queuedHint - resumeProcessedHint).coerceAtLeast(0),
                processed = resumeProcessedHint,
                total = queuedHint,
                currentItem = if (resumeProcessedHint > 0) {
                    previousState.currentItem.ifBlank { "正在恢复上次整理进度…" }
                } else if (fullScan) {
                    "正在读取系统已授权文件范围…"
                } else {
                    ""
                },
            )
        }
        try {
            val assets = runCatching {
                if (includeDocuments) queryCommonAssets(limit) else queryMedia(limit)
            }.getOrElse { throwable ->
                Log.e(TAG, "Common asset scan failed", throwable)
                if (publishScannerState) {
                    updateScanState(status = "failed_retry", retryCount = scannerState().retryCount + 1)
                    if (scheduleDeepAnalysis) {
                        updateMaintenanceState(
                            status = "idle",
                            stageTitle = "后台维护未运行",
                            detail = "前台整理未成功启动，后台 AI 深度分析暂未开始。",
                            processed = 0,
                            total = 0,
                            currentItem = "",
                        )
                    }
                }
                return stats().copy(lastScanNote = "整理失败：${throwable.message ?: throwable::class.java.simpleName}")
            }
            val queriedAt = SystemClock.elapsedRealtime()
            val resumeProcessed = resumeProcessedHint.coerceAtMost(assets.size)
            val remainingAssets = if (resumeProcessed > 0) assets.drop(resumeProcessed) else assets
            if (publishScannerState) {
                updateScanState(
                    status = "scanning",
                    queued = (assets.size - resumeProcessed).coerceAtLeast(0),
                    processed = resumeProcessed,
                    total = assets.size,
                    currentItem = if (remainingAssets.isEmpty()) "" else previousState.currentItem,
                )
            }
            val missingMarked = writeAssets(
                remainingAssets,
                deepAnalysisLimit = mediaAnalysisBudget(remainingAssets.size),
                markMissingMediaStoreAssets = fullScan,
                publishScannerState = publishScannerState,
                initialProcessed = resumeProcessed,
                progressTotal = assets.size,
            )
            val writtenAt = SystemClock.elapsedRealtime()
            val state = scannerState()
            val cancelled = prefs.getBoolean(KEY_SCAN_CANCELLED, false)
            val finalStatus = when {
                !publishScannerState -> "completed"
                cancelled -> "idle"
                state.status == "paused" || state.status == "pausing" -> "paused"
                else -> "completed"
            }
            if (publishScannerState) {
                prefs.edit()
                    .putBoolean(KEY_SCAN_CANCELLED, false)
                    .putBoolean(KEY_SCAN_PAUSED, false)
                    .apply()
                if (finalStatus == "paused") {
                    updateScanState(status = finalStatus, queued = (state.total - state.processed).coerceAtLeast(0))
                } else {
                    updateScanState(status = finalStatus, queued = 0, processed = 0, total = 0, currentItem = "")
                }
            }
            val scanned = if (publishScannerState) {
                state.processed.coerceAtLeast(assets.size.takeIf { finalStatus == "completed" } ?: state.processed)
            } else {
                assets.size
            }
            val scope = if (includeDocuments) "常用资产" else "已授权媒体"
            val scanMode = if (fullScan) "全量整理" else "快速整理"
            val removalNote = if (missingMarked > 0) "已同步移出 $missingMarked 条本轮未再发现的已删除/失效资产。" else ""
            val settings = maintenanceSettings()
            val backgroundNote = if (scheduleDeepAnalysis && finalStatus == "completed" && !settings.paused && !settings.stopped) {
                val backgroundSettings = settings.copy(enabled = true)
                if (!settings.enabled) {
                    saveMaintenanceSettings(backgroundSettings)
                }
                enqueueBackgroundMaintenance(backgroundSettings)
                updateMaintenanceState(
                    status = "queued",
                    stageTitle = "等待后台 AI 深度分析",
                    detail = maintenanceConstraintSummary(backgroundSettings),
                    processed = 0,
                    total = 0,
                    currentItem = "",
                )
                "已完成快速整理；少量高价值资产已优先做本机识别，其余结果会由后台分批继续补全。"
            } else {
                if (scheduleDeepAnalysis) {
                    when (finalStatus) {
                        "paused" -> updateMaintenanceState(
                            status = "paused",
                            stageTitle = "后台维护等待继续整理",
                            detail = "前台整理已暂停；继续整理完成后会自动排队做后台 AI 深度分析。",
                            processed = 0,
                            total = 0,
                            currentItem = "",
                        )
                        "idle" -> updateMaintenanceState(
                            status = "idle",
                            stageTitle = "后台维护未运行",
                            detail = "本次前台整理已结束，后台 AI 深度分析未继续排队。",
                            processed = 0,
                            total = 0,
                            currentItem = "",
                        )
                    }
                }
                "当前以前台快速整理为主；后台维护暂停或停止时，其余 AI 深度分析会留待稍后继续。"
            }
            val note = "$scanMode $scanned 个$scope。查询 ${queriedAt - startedAt}ms，写入 ${writtenAt - queriedAt}ms。$removalNote$backgroundNote"
            Log.i(TAG, "Common asset scan finished: count=$scanned includeDocuments=$includeDocuments totalMs=${writtenAt - startedAt}")
            return stats().copy(lastScanNote = note)
        } catch (throwable: Throwable) {
            if (publishScannerState) {
                updateScanState(
                    status = "failed_retry",
                    retryCount = scannerState().retryCount + 1,
                    currentItem = "",
                )
                if (scheduleDeepAnalysis) {
                    updateMaintenanceState(
                        status = "idle",
                        stageTitle = "后台维护未运行",
                        detail = "前台整理中断，后台 AI 深度分析暂未继续。",
                        processed = 0,
                        total = 0,
                        currentItem = "",
                    )
                }
            }
            throw throwable
        } finally {
            if (publishScannerState) {
                prefs.edit().putBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false).apply()
            }
        }
    }

    fun importDocument(uri: Uri): VaultStats {
        ensureModelTemplate()
        appContext.contentResolver.takePersistableReadPermissionIfPossible(uri)
        val asset = appContext.contentResolver.describeUri(uri)
        updateScanState(status = "queued", queued = 1, processed = 0, total = 1, currentItem = asset.displayName)
        writeAssets(listOf(asset), deepAnalysisLimit = 1)
        updateScanState(status = "completed", queued = 0, processed = 1, total = 1, currentItem = "")
        return stats().copy(lastScanNote = "Imported one SAF document into the local index.")
    }

    fun exportIndexBackup(uri: Uri, userSecret: String): VaultStats {
        val secret = userSecret.trim()
        require(secret.length >= MIN_BACKUP_SECRET_LENGTH) { "请设置至少 $MIN_BACKUP_SECRET_LENGTH 位的备份密码，或使用生成的恢复密钥。" }
        val payload = readDb { readable ->
            JSONObject()
                .put("schema", "kernelvault.index.backup")
                .put("version", 1)
                .put("exported_at", System.currentTimeMillis())
                .put("assets", readable.exportTable("assets"))
                .put("scan_sources", readable.exportTable("scan_sources"))
                .put("source_directories", readable.exportTable("source_directories"))
        }
        val envelope = encryptBackupPayload(payload, secret)
        appContext.contentResolver.openOutputStream(uri)?.use { output ->
            output.writer(Charsets.UTF_8).use { writer ->
                writer.write(envelope.toString())
            }
        } ?: error("无法打开备份导出位置")
        return stats().copy(lastScanNote = "已导出用户密码/恢复密钥加密的 .kvault。备份只包含索引和人工修正，不复制原始文件。")
    }

    fun importIndexBackup(uri: Uri, userSecret: String): VaultStats {
        val text = appContext.contentResolver.openInputStream(uri)?.use { input ->
            input.reader(Charsets.UTF_8).readText()
        } ?: error("无法读取索引备份")
        val payload = decryptBackupEnvelope(JSONObject(text), userSecret.trim())
        require(payload.optString("schema") == "kernelvault.index.backup") { "不是 KernelVault 索引备份文件" }
        var importedAssets = 0
        synchronized(foregroundWriteLock) {
            runWithBusyRetry("importIndexBackup") {
                writeDb { writable ->
                    writable.beginTransaction()
                    try {
                        importedAssets = writable.importTable("assets", payload.optJSONArray("assets").orEmptyArray())
                        writable.importTable("scan_sources", payload.optJSONArray("scan_sources").orEmptyArray())
                        writable.importTable("source_directories", payload.optJSONArray("source_directories").orEmptyArray())
                        writable.setTransactionSuccessful()
                    } finally {
                        writable.endTransaction()
                    }
                }
            }
        }
        rebuildFts()
        return checkConsistency().copy(lastScanNote = "已导入 $importedAssets 条索引备份，并完成一致性检查。")
    }

    /**
     * Runs a heavy DB writer (full index rebuild / self-test) with exclusive access:
     * sets a guard flag so a freshly-scheduled maintenance batch bails out, cancels any queued
     * WorkManager run, and waits for an in-flight batch to leave the "running" state before starting.
     */
    private fun <T> withHeavyOpGuard(block: () -> T): T {
        prefs.edit().putBoolean(KEY_HEAVY_OP_ACTIVE, true).apply()
        runCatching { WorkManager.getInstance(appContext).cancelUniqueWork(BACKGROUND_WORK_NAME) }
        // Wait (bounded) for an already-running background batch to finish its current step.
        val deadline = SystemClock.elapsedRealtime() + HEAVY_OP_WAIT_MAX_MS
        while (
            prefs.getString(KEY_MAINTENANCE_STATUS, "idle") == "running" &&
            SystemClock.elapsedRealtime() < deadline
        ) {
            Thread.sleep(HEAVY_OP_WAIT_POLL_MS)
        }
        return try {
            block()
        } finally {
            prefs.edit().putBoolean(KEY_HEAVY_OP_ACTIVE, false).apply()
        }
    }

    fun rebuildFts(): VaultStats = withHeavyOpGuard { rebuildFtsInternal() }

    private fun rebuildFtsInternal(): VaultStats {
        val rebuilt = synchronized(foregroundWriteLock) {
            runWithBusyRetry("rebuildFts") {
                writeDb { writable ->
                    writable.beginTransaction()
                    try {
                        if (db.hasFts) writable.execSQL("DELETE FROM assets_fts")
                        writable.execSQL("DELETE FROM asset_terms")
                        writable.execSQL("DELETE FROM asset_vectors")
                        writable.rawQuery(
                            "SELECT media_id FROM assets",
                            emptyArray(),
                        ).use { cursor ->
                            var count = 0
                            while (cursor.moveToNext()) {
                                refreshSearchIndexes(writable, cursor.getLong(0))
                                count += 1
                            }
                            writable.setTransactionSuccessful()
                            count
                        }
                    } finally {
                        writable.endTransaction()
                    }
                }
            }
        }
        return if (rebuilt >= 0) {
            val hnswBuilt = rebuildHnswIndex(localEmbeddingProvider)
            val mode = if (db.hasFts) "FTS5、轻量倒排和本地语义索引" else "轻量倒排和本地语义索引"
            val hnswNote = if (hnswBuilt > 0) "，并重建 HNSW 图索引（$hnswBuilt 个向量）" else ""
            stats().copy(lastScanNote = "已重建 $rebuilt 条资产的$mode$hnswNote；AI 标签和人工标签没有被改动。")
        } else {
            stats().copy(lastScanNote = "FTS5 is unavailable on this device. Search is using LIKE fallback; evaluate a lightweight inverted index next.")
        }
    }

    /**
     * Builds (and persists) the HNSW graph for one embedding model from its asset_vectors rows.
     * Returns the number of vectors indexed. Safe to call after a rebuild; replaces the cache.
     */
    private fun rebuildHnswIndex(provider: LocalEmbeddingProvider): Int {
        val rows = readDb { readable ->
            readable.rawQuery(
                "SELECT asset_id, vector FROM asset_vectors WHERE model = ?",
                arrayOf(provider.modelId),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val vector = cursor.getStringOrBlank(1).toFloatVector()
                        if (vector.isNotEmpty()) add(id to vector)
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            synchronized(hnswCacheLock) { hnswCache[provider.modelId] = null }
            runCatching { hnswFileFor(provider.modelId).delete() }
            return 0
        }
        val dimensions = rows.first().second.size
        val index = KernelVaultHnsw.create(dimensions = dimensions)
        for ((id, vector) in rows) index.add(id, vector)
        index.save(hnswFileFor(provider.modelId))
        synchronized(hnswCacheLock) { hnswCache[provider.modelId] = index }
        Log.i(TAG, "Rebuilt HNSW index model=${provider.modelId} vectors=${index.size} dim=$dimensions")
        return index.size
    }

    private fun hnswFileFor(modelId: String): File {
        val safeName = modelId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return File(hnswIndexDir, "$safeName.hnsw")
    }

    /** Returns the in-memory HNSW index for a model, loading from disk on first use. */
    private fun hnswIndexFor(provider: LocalEmbeddingProvider): KernelVaultHnsw? {
        synchronized(hnswCacheLock) {
            if (hnswCache.containsKey(provider.modelId)) return hnswCache[provider.modelId]
            val loaded = KernelVaultHnsw.load(hnswFileFor(provider.modelId))
            hnswCache[provider.modelId] = loaded
            return loaded
        }
    }

    fun checkConsistency(publishScannerState: Boolean = true): VaultStats {
        val pointers = readDb { readable ->
            readable.rawQuery(
                "SELECT media_id, uri FROM assets ORDER BY updated_at DESC",
                emptyArray(),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(cursor.getLong(0) to cursor.getString(1))
                    }
                }
            }
        }
        var present = 0
        var missing = 0
        var permissionLost = 0
        if (publishScannerState) {
            updateScanState(status = "scanning", queued = pointers.size, processed = 0, total = pointers.size, currentItem = "一致性检查")
        }
        acquireForegroundWriteGuard("checkConsistency") {
            writeDb { writable ->
                writable.beginTransaction()
                try {
                    pointers.forEachIndexed { index, (mediaId, uriString) ->
                        val state = checkAssetReachable(uriString)
                        when (state) {
                            "present" -> present += 1
                            "permission_lost" -> permissionLost += 1
                            else -> missing += 1
                        }
                        val now = System.currentTimeMillis()
                        writable.execSQL(
                            """
                            UPDATE assets
                            SET exists_state = ?, updated_at = ?
                            WHERE media_id = ?
                            """.trimIndent(),
                            arrayOf<Any>(state, now, mediaId),
                        )
                        if (publishScannerState && (index == pointers.lastIndex || index % SCAN_PROGRESS_UPDATE_STEP == 0)) {
                            updateScanState(
                                status = "scanning",
                                queued = (pointers.size - index - 1).coerceAtLeast(0),
                                processed = index + 1,
                                total = pointers.size,
                            )
                        }
                    }
                    refreshSourceConsistency(writable)
                    writable.setTransactionSuccessful()
                } finally {
                    writable.endTransaction()
                }
            }
        }
        if (publishScannerState) {
            updateScanState(status = "completed", queued = 0, processed = pointers.size, total = pointers.size, currentItem = "")
        }
        return stats().copy(lastScanNote = "一致性检查完成：可访问 $present 条，文件失效 $missing 条，权限丢失 $permissionLost 条。原始文件未被移动或删除。")
    }

    fun requestAiReanalysis(): VaultStats {
        val settings = maintenanceSettings().copy(enabled = true, paused = false, stopped = false)
        updateMaintenanceSettings(settings)
        val pending = pendingDeepAnalysisCount()
        updateMaintenanceState(
            status = "queued",
            stageTitle = "已加入后台 AI 深度分析队列",
            detail = if (pending > 0) {
                "待系统满足约束后，分批分析 $pending 条快速索引资产；前台通知和首页状态卡都会继续显示进度。"
            } else {
                "当前没有待补做 AI 深度分析的资产。"
            },
            processed = 0,
            total = pending,
            currentItem = "",
        )
        return stats().copy(lastScanNote = "已把 $pending 条快速索引资产加入低功耗 AI 深度分析队列；人工标签、备注和风险修正会被保留。")
    }

    fun reanalyzeAssetNow(mediaId: Long): VaultStats = withHeavyOpGuard {
        val asset = assetById(mediaId) ?: return@withHeavyOpGuard stats().copy(lastScanNote = "没有找到这条资产，无法执行本机 AI 精修。")
        if (!asset.shouldRunVisibleAiAnalysis()) {
            return@withHeavyOpGuard stats().copy(lastScanNote = "当前仅支持对图片和文档执行本机 AI 精修；这条资产已保留首轮整理结果。")
        }
        if (!hasCompleteVisionModelFilesOnly()) {
            return@withHeavyOpGuard stats().copy(lastScanNote = "本机视觉模型文件还不完整，无法执行真实 AI 精修；当前仍保留快速整理结果。")
        }
        Log.i(TAG, "Single asset AI refine started: id=${asset.id} name=${asset.displayName} mime=${asset.mimeType}")
        writeAssets(
            assets = listOf(asset),
            deepAnalysisLimit = 1,
            publishScannerState = false,
            forceVisibleAiAnalysis = true,
        )
        val updated = assetById(mediaId)
        val source = updated?.analysisSource.orEmpty()
        val sourceText = analysisSourceSummary(source)
        val tagsText = updated?.aiTags.orEmpty().take(6).joinToString(" / ").ifBlank { "暂无 AI 标签" }
        val summaryText = updated?.summary.orEmpty().ifBlank { "暂无 AI 摘要" }.take(160)
        Log.i(
            TAG,
            "Single asset AI refine finished: id=$mediaId source=$source tags=$tagsText summary=${summaryText.take(96)}",
        )
        val note = if (source == "mnn_vlm" || source == "mnn_repaired") {
            "本机 AI 精修完成：${sourceText}；AI 标签：$tagsText；摘要：$summaryText"
        } else {
            "本机 AI 精修已返回，但当前仍是${sourceText}；AI 标签：$tagsText；摘要：$summaryText。若持续如此，需要继续检查 MNN 输出。"
        }
        return@withHeavyOpGuard stats().copy(lastScanNote = note)
    }

    fun scheduleBackgroundScan(): VaultStats {
        val settings = maintenanceSettings().copy(enabled = true, paused = false, stopped = false)
        updateMaintenanceSettings(settings)
        updateMaintenanceState(
            status = "queued",
            stageTitle = "后台维护已排队",
            detail = "系统会在满足约束后检查新增/删除资源，并继续分批做 AI 深度分析。",
            processed = 0,
            total = 0,
            currentItem = "",
        )
        return stats().copy(lastScanNote = "后台维护已排队：系统会在约束满足时检查新增/删除资源，并分批做 AI 深度分析。")
    }

    fun clearStaleHeavyOperation(reason: String): VaultStats {
        if (prefs.getBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false)) {
            return stats().copy(lastScanNote = "前台整理仍在运行，暂不清理重任务状态。")
        }
        if (!prefs.getBoolean(KEY_HEAVY_OP_ACTIVE, false)) {
            return stats().copy(lastScanNote = "当前没有残留的重任务状态。")
        }
        prefs.edit().putBoolean(KEY_HEAVY_OP_ACTIVE, false).apply()
        Log.w(TAG, "Cleared stale heavy operation flag: reason=$reason")
        if (maintenanceSettings().enabled) {
            updateMaintenanceState(
                status = "queued",
                stageTitle = "后台维护已排队",
                detail = "已清理上次本机 AI 精修超时留下的重任务标记，后台维护会稍后继续。",
                processed = 0,
                total = 0,
                currentItem = "",
            )
            enqueueBackgroundMaintenance(maintenanceSettings(), delaySeconds = BACKGROUND_RESCHEDULE_SECONDS)
        }
        return stats().copy(lastScanNote = "已清理本机 AI 精修超时留下的重任务状态。")
    }

    fun runBackgroundMaintenanceBatch(onProgress: ((String, String, Int?, Int?) -> Unit)? = null): VaultStats {
        val settings = maintenanceSettings()
        if (prefs.getBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false)) {
            val resumeSettings = settings.copy(enabled = true, paused = false, stopped = false)
            saveMaintenanceSettings(resumeSettings)
            enqueueBackgroundMaintenance(resumeSettings, delaySeconds = BACKGROUND_RESCHEDULE_SECONDS)
            updateMaintenanceState(
                status = "waiting_foreground",
                stageTitle = "等待前台整理完成",
                detail = "当前正在进行手动整理；后台维护会在这轮结束后自动继续。",
                processed = 0,
                total = 0,
                currentItem = "",
            )
            return stats().copy(lastScanNote = "前台整理进行中，后台维护本轮跳过并重新排队。")
        }
        if (prefs.getBoolean(KEY_HEAVY_OP_ACTIVE, false)) {
            // A foreground heavy op (full rebuild / self-test) holds the DB; don't start a second
            // writer or we hit SQLITE_BUSY and corrupt the run. Reschedule and bail out cleanly.
            enqueueBackgroundMaintenance(settings, delaySeconds = BACKGROUND_RESCHEDULE_SECONDS)
            updateMaintenanceState(
                status = "queued",
                stageTitle = "等待前台重型任务完成",
                detail = "正在进行索引重建或自检，后台维护稍后自动继续。",
                processed = 0,
                total = 0,
                currentItem = "",
            )
            return stats().copy(lastScanNote = "前台重型任务进行中，后台维护本轮跳过并重新排队。")
        }
        if (!settings.enabled || settings.paused || settings.stopped) {
            updateMaintenanceState(
                status = if (settings.stopped) "stopped" else if (settings.paused) "paused" else "idle",
                stageTitle = "后台维护未运行",
                detail = "当前处于关闭、暂停或彻底停止状态。",
                processed = 0,
                total = 0,
                currentItem = "",
            )
            return stats().copy(lastScanNote = "后台维护未运行：当前处于关闭、暂停或彻底停止状态。")
        }
        updateMaintenanceState(
            status = "running",
            stageTitle = "后台维护准备中",
            detail = "准备检查新增资源与 AI 队列。",
            processed = 0,
            total = 0,
            currentItem = "",
        )
        onProgress?.invoke("KernelVault 后台维护", "准备检查新增资源与 AI 队列。", null, null)
        val broadAccess = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        updateMaintenanceState(
            status = "running",
            stageTitle = "后台增量整理",
            detail = if (broadAccess) "正在检查图片、视频、音频和常用文档的增量变化。" else "正在检查当前已授权媒体的增量变化。",
            processed = 0,
            total = 0,
            currentItem = "",
        )
        val indexed = scanCommonAssets(
            limit = BACKGROUND_INDEX_SCAN_LIMIT,
            includeDocuments = broadAccess,
            scheduleDeepAnalysis = false,
            publishScannerState = false,
        )
        updateMaintenanceState(
            status = "running",
            stageTitle = "一致性检查",
            detail = "本批已整理 ${indexed.total} 条索引，开始校验文件可访问性。",
            processed = 0,
            total = 0,
            currentItem = "",
        )
        onProgress?.invoke("KernelVault 一致性检查", "本批已整理 ${indexed.total} 条索引，开始校验文件可访问性。", null, null)
        val consistency = checkConsistency(publishScannerState = false)
        val pendingBefore = pendingDeepAnalysisCount().coerceAtMost(BACKGROUND_AI_BATCH_LIMIT)
        updateMaintenanceState(
            status = "running",
            stageTitle = "后台 AI 深度分析",
            detail = if (pendingBefore > 0) "准备分析 $pendingBefore 条快速索引资产。" else "当前没有待分析资产。",
            processed = 0,
            total = pendingBefore,
            currentItem = "",
        )
        onProgress?.invoke(
            "KernelVault AI 深度分析",
            if (pendingBefore > 0) "准备分析 $pendingBefore 条快速索引资产。" else "当前没有待分析资产。",
            if (pendingBefore > 0) 0 else null,
            pendingBefore.takeIf { it > 0 },
        )
        val analyzed = analyzeNextBatch(BACKGROUND_AI_BATCH_LIMIT, publishScannerState = false) { processed, total, currentItem ->
            updateMaintenanceState(
                status = "running",
                stageTitle = "后台 AI 深度分析",
                detail = "正在识别：$currentItem",
                processed = processed,
                total = total,
                currentItem = currentItem,
            )
            onProgress?.invoke(
                "KernelVault AI 深度分析",
                "正在识别：$currentItem",
                processed,
                total,
            )
        }
        val pending = pendingDeepAnalysisCount()
        if (pending > 0) {
            enqueueBackgroundMaintenance(settings, delaySeconds = BACKGROUND_RESCHEDULE_SECONDS)
            updateMaintenanceState(
                status = "queued",
                stageTitle = "等待下一批后台 AI 分析",
                detail = "本批已完成 $analyzed 条，剩余 $pending 条；系统满足约束后会继续拉起下一批。",
                processed = analyzed,
                total = analyzed,
                currentItem = "",
            )
        } else {
            updateMaintenanceState(
                status = "completed",
                stageTitle = "后台维护完成",
                detail = "一致性检查 ${consistency.total} 条，本批深度分析 $analyzed 条，当前没有剩余待分析资产。",
                processed = analyzed,
                total = analyzed,
                currentItem = "",
            )
        }
        onProgress?.invoke(
            "KernelVault 后台维护完成",
            "一致性检查 ${consistency.total} 条，本批深度分析 $analyzed 条，剩余 $pending 条。",
            analyzed.takeIf { it > 0 },
            analyzed.takeIf { it > 0 },
        )
        return stats().copy(
            lastScanNote = "后台维护完成：${indexed.total} 条索引参与增量同步，${consistency.total} 条完成一致性检查，本批深度分析 $analyzed 条，剩余 $pending 条。",
        )
    }

    private fun enqueueBackgroundMaintenance(settings: BackgroundMaintenanceSettings, delaySeconds: Long = 2L) {
        if (!settings.enabled || settings.paused || settings.stopped) return
        val constraints = Constraints.Builder()
            .setRequiresCharging(settings.chargingOnly)
            .setRequiresBatteryNotLow(settings.batteryNotLow)
            .setRequiresStorageNotLow(settings.storageNotLow)
            .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.NOT_REQUIRED)
            .build()
        val effectiveDelaySeconds = if (settings.idleOnly) {
            maxOf(delaySeconds, BACKGROUND_LOW_POWER_DELAY_SECONDS)
        } else {
            delaySeconds
        }
        val request = OneTimeWorkRequestBuilder<KernelVaultScanWorker>()
            .setInitialDelay(effectiveDelaySeconds, TimeUnit.SECONDS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            BACKGROUND_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    private fun pendingDeepAnalysisCount(): Int {
        return readDb { readable ->
            readable.rawQuery(
                """
                SELECT COUNT(*)
                FROM assets
                WHERE exists_state = 'present'
                  AND (analysis_source = '' OR analysis_source IN (${QUICK_ANALYSIS_SOURCES.joinToString(",") { "?" }}))
                """.trimIndent(),
                QUICK_ANALYSIS_SOURCES.toTypedArray(),
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }
    }

    private fun analyzeNextBatch(
        limit: Int,
        publishScannerState: Boolean = true,
        onProgress: ((Int, Int, String) -> Unit)? = null,
    ): Int {
        val assets = readDb { readable ->
            readable.rawQuery(
                """
                SELECT media_id, display_name, uri, mime_type, size_bytes, tags, ai_visible_tags, privacy, summary,
                       reviewed, source, indexed_at, asset_hash, local_path,
                       analysis_source, analysis_runtime, analyzed_at, '',
                       user_tags, user_privacy, user_note, exists_state, last_seen_at, source_id, document_id,
                       user_summary, tag_categories
                FROM assets
                WHERE exists_state = 'present'
                  AND (analysis_source = '' OR analysis_source IN (${QUICK_ANALYSIS_SOURCES.joinToString(",") { "?" }}))
                ORDER BY updated_at ASC
                LIMIT ?
                """.trimIndent(),
                (QUICK_ANALYSIS_SOURCES + limit.toString()).toTypedArray(),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.toVaultAsset())
                }
            }
        }
        if (assets.isEmpty()) return 0
        if (publishScannerState) {
            updateScanState(status = "ai_analysis", queued = assets.size, processed = 0, total = assets.size, currentItem = "")
        }
        writeAssets(assets, deepAnalysisLimit = assets.size, onProgress = onProgress, publishScannerState = publishScannerState)
        if (publishScannerState) {
            updateScanState(status = "completed", queued = 0, processed = assets.size, total = assets.size, currentItem = "")
        }
        return assets.size
    }

    private fun writeAssets(
        assets: List<VaultAsset>,
        deepAnalysisLimit: Int = assets.size,
        markMissingMediaStoreAssets: Boolean = false,
        onProgress: ((Int, Int, String) -> Unit)? = null,
        publishScannerState: Boolean = true,
        initialProcessed: Int = 0,
        progressTotal: Int = initialProcessed + assets.size,
        forceVisibleAiAnalysis: Boolean = false,
    ): Int {
        var written = 0
        var failed = 0
        var paused = false
        var missingMarked = 0
        fun persistAssetSnapshot(
            asset: VaultAsset,
            analysis: Analysis,
            assetHash: String,
            localPath: String,
        ) {
            val now = System.currentTimeMillis()
            val aiVisibleTagsJson = JSONArray(analysis.tags.cleanVisibleTags()).toString()
            val internalTagsJson = JSONArray(
                buildInternalSearchTags(
                    asset = asset,
                    visibleAiTags = analysis.tags,
                    legacyTags = asset.tags,
                ),
            ).toString()
            acquireForegroundWriteGuard("writeAssets:${asset.id}") {
                writeDb { writable ->
                    writable.beginTransaction()
                    try {
                        writable.execSQL(
                            """
                            INSERT OR REPLACE INTO assets(
                                media_id, display_name, uri, mime_type, size_bytes, tags, ai_visible_tags, privacy, summary,
                                reviewed, source, indexed_at, asset_hash, local_path,
                                analysis_source, analysis_runtime, analyzed_at, source_id, document_id,
                                exists_state, last_seen_at, user_tags, user_hidden_tags, user_privacy, user_note,
                                user_summary, tag_categories, updated_at
                            ) VALUES (
                                ?, ?, ?, ?, ?, ?, ?, ?, ?,
                                COALESCE((SELECT reviewed FROM assets WHERE media_id = ?), 0),
                                ?, ?, ?, ?, ?, ?, ?, ?, ?, 'present', ?,
                                COALESCE((SELECT user_tags FROM assets WHERE media_id = ?), '[]'),
                                COALESCE((SELECT user_hidden_tags FROM assets WHERE media_id = ?), '[]'),
                                COALESCE((SELECT user_privacy FROM assets WHERE media_id = ?), ''),
                                COALESCE((SELECT user_note FROM assets WHERE media_id = ?), ''),
                                COALESCE((SELECT user_summary FROM assets WHERE media_id = ?), ''),
                                COALESCE((SELECT tag_categories FROM assets WHERE media_id = ?), '{}'),
                                ?
                            )
                            """.trimIndent(),
                            arrayOf<Any>(
                                asset.id,
                                asset.displayName,
                                asset.uri,
                                asset.mimeType,
                                asset.sizeBytes,
                                internalTagsJson,
                                aiVisibleTagsJson,
                                analysis.privacy,
                                analysis.summary,
                                asset.id,
                                asset.source,
                                now,
                                assetHash,
                                localPath,
                                analysis.source,
                                analysis.runtime,
                                analysis.analyzedAt,
                                asset.sourceId,
                                asset.documentId,
                                asset.lastSeenAt.takeIf { it > 0L } ?: now,
                                asset.id,
                                asset.id,
                                asset.id,
                                asset.id,
                                asset.id,
                                asset.id,
                                now,
                            ),
                        )
                        refreshSearchIndexes(writable, asset.id)
                        writable.setTransactionSuccessful()
                    } finally {
                        writable.endTransaction()
                    }
                }
            }
        }
        val visibleAiTargets = if (deepAnalysisLimit > 0 && hasCompleteVisionModelFiles()) {
            if (forceVisibleAiAnalysis) {
                assets.asSequence()
                    .filter { it.shouldRunVisibleAiAnalysis() }
                    .take(deepAnalysisLimit)
                    .map { it.id }
                    .toSet()
            } else {
                selectVisibleAiTargets(assets, deepAnalysisLimit)
            }
        } else {
            emptySet()
        }
        for (asset in assets) {
            if (publishScannerState && prefs.getBoolean(KEY_SCAN_PAUSED, false)) {
                paused = true
                updateScanState(status = "paused")
                break
            }
            if (publishScannerState) {
                val currentName = asset.displayName.ifBlank { asset.uri }
                val processedCount = initialProcessed + written
                updateScanState(
                    status = "scanning",
                    queued = (progressTotal - processedCount).coerceAtLeast(0),
                    processed = processedCount,
                    total = progressTotal,
                    currentItem = currentName,
                )
            }
            val shouldRunVision = asset.id in visibleAiTargets
            if (shouldRunVision && publishScannerState) {
                val quickAnalysis = quickIndexAnalysis(asset).normalizeForAsset(asset)
                persistAssetSnapshot(
                    asset = asset,
                    analysis = quickAnalysis,
                    assetHash = asset.fingerprint(),
                    localPath = "",
                )
                written += 1
                val processedCount = initialProcessed + written
                updateScanState(
                    status = "scanning",
                    queued = (progressTotal - processedCount).coerceAtLeast(0),
                    processed = processedCount,
                    total = progressTotal,
                    currentItem = asset.displayName.ifBlank { asset.uri },
                )
                onProgress?.invoke(processedCount, progressTotal, asset.displayName.ifBlank { asset.uri })
                if (prefs.getBoolean(KEY_SCAN_PAUSED, false)) {
                    paused = true
                    updateScanState(status = "paused")
                    break
                }
                val cached = cacheAssetForAnalysis(asset).also { if (it.localPath.isBlank()) failed += 1 }
                val preserved = readDb { readable -> readable.preservedAnalysis(asset.id, cached.sha256) }
                val analysis = preserved?.analysis ?: analyze(
                    asset.displayName,
                    asset.mimeType,
                    asset.sizeBytes,
                    asset.uri,
                    cached.localPath,
                ).normalizeForAsset(asset)
                val localPath = preserved?.localPath ?: cached.localPath
                persistAssetSnapshot(
                    asset = asset,
                    analysis = analysis,
                    assetHash = cached.sha256,
                    localPath = localPath,
                )
                continue
            }
            val cached = if (shouldRunVision) {
                cacheAssetForAnalysis(asset).also { if (it.localPath.isBlank()) failed += 1 }
            } else {
                CachedAsset(
                    sha256 = asset.fingerprint(),
                    localPath = "",
                )
            }
            val preserved = if (!shouldRunVision) {
                readDb { readable -> readable.preservedAnalysis(asset.id, cached.sha256) }
            } else {
                null
            }
            val analysis = preserved?.analysis ?: if (shouldRunVision) {
                analyze(asset.displayName, asset.mimeType, asset.sizeBytes, asset.uri, cached.localPath)
            } else {
                quickIndexAnalysis(asset)
            }.normalizeForAsset(asset)
            val localPath = preserved?.localPath ?: cached.localPath
            persistAssetSnapshot(
                asset = asset,
                analysis = analysis,
                assetHash = cached.sha256,
                localPath = localPath,
            )
            written += 1
            if (publishScannerState) {
                val processedCount = initialProcessed + written
                updateScanState(
                    status = "scanning",
                    queued = (progressTotal - processedCount).coerceAtLeast(0),
                    processed = processedCount,
                    total = progressTotal,
                    currentItem = asset.displayName.ifBlank { asset.uri },
                )
            }
            onProgress?.invoke(initialProcessed + written, progressTotal, asset.displayName.ifBlank { asset.uri })
        }
        if (!paused && markMissingMediaStoreAssets) {
            acquireForegroundWriteGuard("writeAssets:missing_mark") {
                writeDb { writable ->
                    missingMarked = markMissingMediaStoreAssetsNotSeen(writable, assets.map { it.id })
                }
            }
        }
        if (paused || failed > 0) {
            Log.i(TAG, "Scan write finished: written=$written failed=$failed paused=$paused")
        }
        return missingMarked
    }

    private fun markMissingMediaStoreAssetsNotSeen(writable: SQLiteDatabase, seenIds: List<Long>): Int {
        // The scan that produced `seenIds` is filtered (by extension, size, ignored paths), so it is
        // NOT a reliable "what still exists" signal — using it directly wrongly evicts real files that
        // simply fall outside the filter. Ground truth for existence is the unfiltered MediaStore id set.
        val liveIds = queryLiveMediaStoreIds() ?: run {
            Log.w(TAG, "Skip missing-mark: could not read live MediaStore ids.")
            return 0
        }
        if (liveIds.isEmpty()) {
            // Either no media on device or the provider returned nothing; don't risk evicting everything.
            Log.w(TAG, "Skip missing-mark: live MediaStore id set was empty.")
            return 0
        }
        // An indexed mediastore asset is missing only if its id is no longer present in MediaStore,
        // OR it was re-seen-filtered this round (still present) — the union keeps anything still alive.
        val stillPresent = (liveIds + seenIds).toHashSet()
        val now = System.currentTimeMillis()
        val indexedPresentIds = writable.rawQuery(
            """
            SELECT media_id
            FROM assets
            WHERE source = 'mediastore'
              AND exists_state = 'present'
            """.trimIndent(),
            emptyArray(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getLong(0))
                }
            }
        }
        val missingIds = indexedPresentIds.filterNot { it in stillPresent }
        missingIds.chunked(400).forEach { chunk ->
            if (chunk.isEmpty()) return@forEach
            val placeholders = chunk.joinToString(",") { "?" }
            writable.execSQL(
                """
                UPDATE assets
                SET exists_state = 'missing', updated_at = ?
                WHERE source = 'mediastore'
                  AND exists_state = 'present'
                  AND media_id IN ($placeholders)
                """.trimIndent(),
                arrayOf(now, *chunk.map { it as Any }.toTypedArray()),
            )
        }
        return missingIds.size
    }

    /**
     * Reads every MediaStore id currently visible to the app (image/video/audio), unfiltered.
     * Returns null when the query itself fails so callers can safely skip destructive missing-marking.
     */
    private fun queryLiveMediaStoreIds(): List<Long>? {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(MediaStore.Files.FileColumns._ID)
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?, ?)"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString(),
        )
        return runCatching {
            appContext.contentResolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                buildList {
                    while (cursor.moveToNext()) add(cursor.getLong(idColumn))
                }
            }
        }.getOrElse {
            Log.w(TAG, "Live MediaStore id query failed", it)
            null
        }
    }

    private fun refreshSearchIndexes(writable: SQLiteDatabase, mediaId: Long) {
        refreshFtsRow(writable, mediaId)
        refreshLocalSearchIndexes(writable, mediaId)
    }

    private fun refreshFtsRow(writable: SQLiteDatabase, mediaId: Long) {
        if (!db.hasFts) return
        writable.execSQL("DELETE FROM assets_fts WHERE rowid = ?", arrayOf(mediaId))
        writable.execSQL(
            """
            INSERT INTO assets_fts(rowid, display_name, tags, summary, mime_type)
            SELECT
                media_id,
                display_name,
                tags || ' ' || ai_visible_tags || ' ' || user_tags || ' ' || tag_categories,
                COALESCE(NULLIF(user_summary, ''), summary) || ' ' || user_note,
                mime_type
            FROM assets
            WHERE media_id = ?
            """.trimIndent(),
            arrayOf<Any>(mediaId),
        )
    }

    private fun refreshLocalSearchIndexes(writable: SQLiteDatabase, mediaId: Long) {
        val text = writable.assetSearchText(mediaId) ?: run {
            writable.execSQL("DELETE FROM asset_terms WHERE asset_id = ?", arrayOf(mediaId))
            writable.execSQL("DELETE FROM asset_vectors WHERE asset_id = ?", arrayOf(mediaId))
            return
        }
        val terms = tokenizeForSearch(text)
        writable.execSQL("DELETE FROM asset_terms WHERE asset_id = ?", arrayOf(mediaId))
        writable.execSQL("DELETE FROM asset_vectors WHERE asset_id = ?", arrayOf(mediaId))
        terms.groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }
            .take(80)
            .forEach { (term, count) ->
                writable.execSQL(
                    "INSERT OR REPLACE INTO asset_terms(asset_id, term, weight) VALUES (?, ?, ?)",
                    arrayOf<Any>(mediaId, term, count.toDouble()),
                )
            }
        writable.execSQL(
            "INSERT OR REPLACE INTO asset_vectors(asset_id, vector, model, updated_at) VALUES (?, ?, ?, ?)",
            arrayOf<Any>(
                mediaId,
                localEmbeddingProvider.encode(localEmbeddingProvider.embedText(text)),
                localEmbeddingProvider.modelId,
                System.currentTimeMillis(),
            ),
        )
    }

    private fun SQLiteDatabase.assetSearchText(mediaId: Long): String? {
        return rawQuery(
            """
            SELECT display_name, mime_type, tags, ai_visible_tags, summary, user_tags, user_note, user_summary, tag_categories, privacy, user_privacy
            FROM assets
            WHERE media_id = ?
            """.trimIndent(),
            arrayOf(mediaId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            listOf(
                cursor.getStringOrBlank(0),
                cursor.getStringOrBlank(1),
                cursor.getStringOrBlank(2),
                cursor.getStringOrBlank(3),
                cursor.getStringOrBlank(7).ifBlank { cursor.getStringOrBlank(4) },
                cursor.getStringOrBlank(5),
                cursor.getStringOrBlank(6),
                cursor.getStringOrBlank(8),
                cursor.getStringOrBlank(10).ifBlank { cursor.getStringOrBlank(9) },
            ).joinToString(" ")
        }
    }

    private enum class SearchMatchSource {
        Fts,
        TokenIndex,
        Semantic,
        Like,
    }

    private fun SQLiteDatabase.decorateSearchResults(
        query: String,
        assets: List<VaultAsset>,
        source: SearchMatchSource,
    ): List<VaultAsset> {
        if (assets.isEmpty()) return emptyList()
        val queryTokens = tokenizeForSearch(query)
            .distinct()
            .filter { it.length >= 2 }
            .take(12)
        if (queryTokens.isEmpty()) {
            return if (source == SearchMatchSource.Semantic) {
                emptyList()
            } else {
                assets.map { it.copy(matchReason = defaultSearchMatchReason(source)) }
            }
        }
        return assets.mapNotNull { asset ->
            val searchText = assetSearchText(asset.id)?.lowercase(Locale.US).orEmpty()
            val matchedTokens = queryTokens.filter { token -> searchText.contains(token) }.distinct().take(4)
            val reason = when {
                matchedTokens.isNotEmpty() -> "命中：${matchedTokens.joinToString("、")}"
                source == SearchMatchSource.Semantic -> null
                else -> defaultSearchMatchReason(source)
            } ?: return@mapNotNull null
            asset.copy(matchReason = reason)
        }
    }

    private fun defaultSearchMatchReason(source: SearchMatchSource): String {
        return when (source) {
            SearchMatchSource.Fts -> "命中标题/标签/摘要"
            SearchMatchSource.TokenIndex -> "命中关键词索引"
            SearchMatchSource.Semantic -> "语义相关"
            SearchMatchSource.Like -> "命中文件名/标签/备注"
        }
    }

    private fun SQLiteDatabase.searchByLocalIndexes(query: String): List<VaultAsset> {
        val tokens = tokenizeForSearch(query).distinct().take(12)
        if (tokens.isEmpty()) return emptyList()
        val placeholders = tokens.joinToString(",") { "?" }
        val termResults = rawQuery(
            """
            SELECT a.media_id, a.display_name, a.uri, a.mime_type, a.size_bytes, a.tags, a.ai_visible_tags, a.privacy, a.summary,
                   a.reviewed, a.source, a.indexed_at, a.asset_hash, a.local_path,
                   a.analysis_source, a.analysis_runtime, a.analyzed_at, 'Matched local tokenizer index',
                   a.user_tags, a.user_privacy, a.user_note, a.exists_state, a.last_seen_at, a.source_id, a.document_id,
                   a.user_summary, a.tag_categories
              FROM asset_terms t
              JOIN assets a ON a.media_id = t.asset_id
              WHERE t.term IN ($placeholders)
              GROUP BY a.media_id
             ORDER BY SUM(t.weight) DESC, ${assetDisplayOrderSql("a")}
              LIMIT 20
              """.trimIndent(),
              tokens.toTypedArray(),
          ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toVaultAsset())
            }
        }
        val decoratedTerms = decorateSearchResults(query, termResults, SearchMatchSource.TokenIndex)
        if (decoratedTerms.size >= 6) return decoratedTerms

        val semanticCandidates = searchByEmbeddingProvider(query, localEmbeddingProvider)
        if (localEmbeddingProvider is MnnEmbeddingProvider) {
            val legacyCandidates = searchByEmbeddingProvider(query, legacyEmbeddingProvider)
            val merged = buildList {
                addAll(semanticCandidates)
                addAll(legacyCandidates.filterNot { legacy -> semanticCandidates.any { it.id == legacy.id } })
            }
            return (decoratedTerms + merged).take(30)
        }
        return (decoratedTerms + semanticCandidates).take(30)
    }

    private fun SQLiteDatabase.searchByEmbeddingProvider(query: String, provider: LocalEmbeddingProvider): List<VaultAsset> {
        val queryVector = provider.embedText(query)
        if (queryVector.isEmpty()) return emptyList()

        // Preferred path: traverse the HNSW graph instead of scanning every vector row.
        val hnsw = hnswIndexFor(provider)
        if (hnsw != null && hnsw.size > 0) {
            val hits = hnsw.search(queryVector, k = 10, ef = provider.semanticCandidateLimit)
                .filter { it.second > provider.semanticScoreThreshold }
            if (hits.isNotEmpty()) {
                val byId = assetsByIds(hits.map { it.first }, "")
                return decorateSearchResults(query, hits.mapNotNull { byId[it.first] }, SearchMatchSource.Semantic)
            }
            // Graph exists but nothing cleared the threshold: nothing to add from this provider.
            return emptyList()
        }

        // Fallback: legacy full scan + cosine sort (used until a rebuild persists the graph).
        return rawQuery(
            """
            SELECT a.media_id, a.display_name, a.uri, a.mime_type, a.size_bytes, a.tags, a.ai_visible_tags, a.privacy, a.summary,
                   a.reviewed, a.source, a.indexed_at, a.asset_hash, a.local_path,
                   a.analysis_source, a.analysis_runtime, a.analyzed_at, 'Matched local semantic vector',
                   a.user_tags, a.user_privacy, a.user_note, a.exists_state, a.last_seen_at, a.source_id, a.document_id,
                   a.user_summary, a.tag_categories,
                   v.vector
              FROM asset_vectors v
              JOIN assets a ON a.media_id = v.asset_id
              WHERE v.model = ?
             ORDER BY ${assetDisplayOrderSql("a")}
              LIMIT ${provider.semanticCandidateLimit}
              """.trimIndent(),
              arrayOf(provider.modelId),
          ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val score = cosineSimilarity(queryVector, cursor.getStringOrBlank(26).toFloatVector())
                    if (score > provider.semanticScoreThreshold) add(score to cursor.toVaultAsset())
                }
            }
        }.sortedByDescending { it.first }
            .map { it.second }
            .take(10)
            .let { decorateSearchResults(query, it, SearchMatchSource.Semantic) }
    }

    /** Loads assets by id (only present ones) into a map, stamping the given match reason. */
    private fun SQLiteDatabase.assetsByIds(ids: List<Long>, matchReason: String): Map<Long, VaultAsset> {
        if (ids.isEmpty()) return emptyMap()
        val result = HashMap<Long, VaultAsset>(ids.size)
        ids.chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            rawQuery(
                """
                SELECT media_id, display_name, uri, mime_type, size_bytes, tags, ai_visible_tags, privacy, summary,
                       reviewed, source, indexed_at, asset_hash, local_path,
                       analysis_source, analysis_runtime, analyzed_at, ?,
                       user_tags, user_privacy, user_note, exists_state, last_seen_at, source_id, document_id,
                       user_summary, tag_categories
                  FROM assets
                  WHERE media_id IN ($placeholders) AND exists_state = 'present'
                """.trimIndent(),
                (listOf(matchReason) + chunk.map { it.toString() }).toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val asset = cursor.toVaultAsset()
                    result[asset.id] = asset
                }
            }
        }
        return result
    }

    private fun SQLiteDatabase.preservedAnalysis(mediaId: Long, nextHash: String): PreservedAnalysis? {
        return rawQuery(
            """
            SELECT ai_visible_tags, privacy, summary, analysis_source, analysis_runtime, analyzed_at, local_path, asset_hash
            FROM assets
            WHERE media_id = ?
            """.trimIndent(),
            arrayOf(mediaId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val existingHash = cursor.getStringOrBlank(7)
            val existingSource = cursor.getStringOrBlank(3)
            val keepDeepAnalysis = existingHash == nextHash && existingSource !in QUICK_ANALYSIS_SOURCES
            if (!keepDeepAnalysis) return@use null
            PreservedAnalysis(
                analysis = Analysis(
                    tags = JSONArray(cursor.getStringOrBlank(0).ifBlank { "[]" }).toStringList(),
                    privacy = normalizePrivacy(cursor.getStringOrBlank(1)),
                    summary = cursor.getStringOrBlank(2),
                    source = existingSource,
                    runtime = cursor.getStringOrBlank(4),
                    analyzedAt = cursor.getLongOrZero(5),
                ),
                localPath = cursor.getStringOrBlank(6),
            )
        }
    }

    private fun checkAssetReachable(uriString: String): String {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return "missing"
        return try {
            appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                descriptor.length
            } ?: appContext.contentResolver.openInputStream(uri)?.use { stream ->
                stream.read(ByteArray(1))
            } ?: return "missing"
            "present"
        } catch (_: SecurityException) {
            "permission_lost"
        } catch (_: FileNotFoundException) {
            "missing"
        } catch (throwable: Throwable) {
            Log.w(TAG, "Consistency check could not open $uriString", throwable)
            "missing"
        }
    }

    private fun refreshSourceConsistency(writable: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        writable.rawQuery(
            """
            SELECT
                source_id,
                COUNT(*) AS total_count,
                SUM(CASE WHEN exists_state != 'present' THEN 1 ELSE 0 END) AS missing_count,
                SUM(CASE WHEN exists_state = 'permission_lost' THEN 1 ELSE 0 END) AS permission_lost_count
            FROM assets
            WHERE source_id != ''
            GROUP BY source_id
            """.trimIndent(),
            emptyArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val sourceId = cursor.getString(0)
                val total = cursor.getInt(1)
                val missing = cursor.getInt(2)
                val lost = cursor.getInt(3)
                val status = when {
                    lost > 0 -> "permission_lost"
                    missing > 0 -> "partial"
                    else -> "granted"
                }
                val detail = when {
                    lost > 0 -> "授权可能已失效：请重新点击授权，让系统窗口恢复读取权限。"
                    missing > 0 -> "目录仍可访问，但部分文件已删除、移动或不可读取。"
                    else -> "来源一致性正常，授权目录中的索引仍可访问。"
                }
                writable.execSQL(
                    """
                    UPDATE source_directories
                    SET asset_count = ?, missing_count = ?, status = ?, updated_at = ?
                    WHERE source_id = ?
                    """.trimIndent(),
                    arrayOf<Any>(total, missing, status, now, sourceId),
                )
                writable.execSQL(
                    """
                    UPDATE scan_sources
                    SET asset_count = ?, status = ?, detail = ?, updated_at = ?
                    WHERE source_id = ?
                    """.trimIndent(),
                    arrayOf<Any>(total, status, detail, now, sourceId),
                )
            }
        }
    }

    private fun queryMedia(limit: Int?): List<VaultAsset> {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?, ?)"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString(),
        )
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"

        return appContext.contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)
            ?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val modifiedColumn = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                buildList {
                    while (cursor.moveToNext() && (limit == null || size < limit)) {
                        val id = cursor.getLong(idColumn)
                        val modifiedSeconds = if (modifiedColumn >= 0) cursor.getLong(modifiedColumn) else 0L
                        add(
                            VaultAsset(
                                id = id,
                                displayName = cursor.getString(nameColumn).orEmpty(),
                                uri = ContentUris.withAppendedId(collection, id).toString(),
                                mimeType = cursor.getString(mimeColumn).orEmpty(),
                                sizeBytes = cursor.getLong(sizeColumn),
                                tags = emptyList(),
                                privacy = "LOW",
                                summary = "",
                                source = "mediastore",
                                lastSeenAt = modifiedSeconds.takeIf { it > 0L }?.times(1000L) ?: System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }.orEmpty()
    }

    private fun queryCommonAssets(limit: Int?): List<VaultAsset> {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
        )
        val selection = """
            (
                ${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?, ?)
                OR ${MediaStore.Files.FileColumns.MIME_TYPE} IN (${COMMON_ASSET_MIME_TYPES.joinToString(",") { "?" }})
                OR ${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?
                OR ${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?
                OR ${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?
                OR ${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?
            )
            AND ${MediaStore.Files.FileColumns.SIZE} <= ?
        """.trimIndent()
        val selectionArgs = buildList {
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString())
            addAll(COMMON_ASSET_MIME_TYPES)
            add("%.docx")
            add("%.xlsx")
            add("%.pptx")
            add("%.kvault")
            add(MAX_COMMON_ASSET_BYTES.toString())
        }.toTypedArray()
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

        return appContext.contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)
            ?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val pathColumn = cursor.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
                val modifiedColumn = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                buildList {
                    while (cursor.moveToNext() && (limit == null || size < limit)) {
                        val name = cursor.getString(nameColumn).orEmpty()
                        val relativePath = if (pathColumn >= 0) cursor.getString(pathColumn).orEmpty() else ""
                        if (relativePath.isIgnoredCommonAssetPath() || !name.isCommonAssetName()) continue
                        val id = cursor.getLong(idColumn)
                        val modifiedSeconds = if (modifiedColumn >= 0) cursor.getLong(modifiedColumn) else 0L
                        add(
                            VaultAsset(
                                id = id,
                                displayName = name,
                                uri = ContentUris.withAppendedId(collection, id).toString(),
                                mimeType = cursor.getString(mimeColumn).orEmpty().ifBlank { mimeFromName(name) },
                                sizeBytes = cursor.getLong(sizeColumn),
                                tags = emptyList(),
                                privacy = "LOW",
                                summary = "",
                                source = "mediastore",
                                lastSeenAt = modifiedSeconds.takeIf { it > 0L }?.times(1000L) ?: System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }.orEmpty()
    }

    private fun scanSafTree(sourceId: String, treeUri: Uri, label: String, limit: Int = SAF_TREE_SCAN_LIMIT): Int {
        val startedAt = SystemClock.elapsedRealtime()
        updateScanState(status = "queued", queued = limit, processed = 0, total = limit, currentItem = label)
        val assets = mutableListOf<VaultAsset>()
        walkSafTree(
            treeUri = treeUri,
            documentId = DocumentsContract.getTreeDocumentId(treeUri),
            sourceId = sourceId,
            output = assets,
            limit = limit,
        )
        updateScanState(status = "scanning", queued = assets.size, processed = 0, total = assets.size, currentItem = label)
        writeAssets(assets, deepAnalysisLimit = 0)
        val now = System.currentTimeMillis()
        writeDb { writable ->
            writable.execSQL(
                "UPDATE scan_sources SET last_scan_at = ?, asset_count = ?, status = 'granted', detail = ?, updated_at = ? WHERE source_id = ?",
                arrayOf<Any>(now, assets.size, "已通过 SAF 递归扫描目录。后续一致性检查会更新失效状态。", now, sourceId),
            )
            writable.execSQL(
                "UPDATE source_directories SET asset_count = ?, last_seen_at = ?, status = 'granted', updated_at = ? WHERE directory_id = ?",
                arrayOf<Any>(assets.size, now, now, sourceId),
            )
        }
        updateScanState(status = "completed", queued = 0, processed = assets.size, total = assets.size, currentItem = "")
        Log.i(TAG, "SAF tree scan finished: source=$sourceId count=${assets.size} ms=${SystemClock.elapsedRealtime() - startedAt}")
        return assets.size
    }

    private fun walkSafTree(
        treeUri: Uri,
        documentId: String,
        sourceId: String,
        output: MutableList<VaultAsset>,
        limit: Int,
        depth: Int = 0,
    ) {
        if (output.size >= limit || depth > SAF_TREE_MAX_DEPTH) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext() && output.size < limit) {
                val childId = cursor.getString(idIndex).orEmpty()
                val name = cursor.getString(nameIndex).orEmpty().ifBlank { childId.substringAfterLast('/') }
                val mime = cursor.getString(mimeIndex).orEmpty().ifBlank { "application/octet-stream" }
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    walkSafTree(treeUri, childId, sourceId, output, limit, depth + 1)
                } else {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    output += VaultAsset(
                        id = stableNegativeId(docUri),
                        displayName = name,
                        uri = docUri.toString(),
                        mimeType = mime,
                        sizeBytes = if (sizeIndex >= 0) cursor.getLong(sizeIndex) else 0L,
                        tags = emptyList(),
                        privacy = "LOW",
                        summary = "",
                        source = "saf_tree",
                        sourceId = sourceId,
                        documentId = childId,
                        lastSeenAt = if (modifiedIndex >= 0) cursor.getLong(modifiedIndex) else System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    private fun analyze(displayName: String, mimeType: String, sizeBytes: Long, assetUri: String, localPath: String): Analysis {
        val runtime = KernelVaultNativeBridge.runtimeSummary()
        val cooldownRemaining = nativeVisionDisabledUntilElapsed - SystemClock.elapsedRealtime()
        if (cooldownRemaining > 0L) {
            Log.w(TAG, "Skip native vision analysis during cooldown: remainingMs=$cooldownRemaining name=$displayName")
            return fallbackAnalysis(displayName, mimeType, localPath, assetUri, runtime)
        }
        val raw = try {
            val task = nativeVisionExecutor.submit<String> {
                remoteAiNativeClient.analyzeAsset(displayName, mimeType, sizeBytes, assetUri, localPath, modelConfigFile.absolutePath)
            }
            nativeVisionInFlight = task
            task.get(NATIVE_VISION_ANALYSIS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (throwable: Throwable) {
            val cause = if (throwable is java.util.concurrent.ExecutionException) throwable.cause ?: throwable else throwable
            if (cause is TimeoutException) {
                nativeVisionDisabledUntilElapsed = SystemClock.elapsedRealtime() + NATIVE_VISION_TIMEOUT_COOLDOWN_MS
                nativeVisionInFlight?.cancel(true)
                remoteAiNativeClient.shutdown("native_vision_timeout")
                clearStaleHeavyOperation("native_vision_timeout")
                Log.e(TAG, "Native asset analysis timed out after ${NATIVE_VISION_ANALYSIS_TIMEOUT_MS}ms: name=$displayName mime=$mimeType localPath=$localPath")
            } else {
                Log.e(TAG, "Native asset analysis failed", cause)
            }
            return fallbackAnalysis(displayName, mimeType, localPath, assetUri, runtime)
        } finally {
            nativeVisionInFlight = null
        }
        return normalizeAnalysis(raw, runtime)
    }

    private fun fallbackAnalysis(displayName: String, mimeType: String, localPath: String, assetUri: String, runtime: String): Analysis {
        return Analysis(
            tags = inferDocumentAwareTags(displayName, mimeType, localPath, assetUri),
            privacy = "LOW",
            summary = buildDocumentAwareSummary(displayName, mimeType, localPath, assetUri),
            source = "kotlin_fallback",
            runtime = runtime,
            analyzedAt = System.currentTimeMillis(),
        )
    }

    private fun findProbeAssetForLiveCheck(): VaultAsset? {
        val existing = runCatching { recentAssets(limit = 40) }.getOrDefault(emptyList())
            .firstOrNull { it.existsState == "present" && it.shouldCacheContentForModel() }
        if (existing != null) return existing
        return runCatching {
            queryCommonAssets(limit = 24).firstOrNull { it.shouldCacheContentForModel() }
                ?: queryMedia(limit = 24).firstOrNull { it.shouldCacheContentForModel() }
        }.getOrNull()
    }

    private fun quickIndexAnalysis(asset: VaultAsset): Analysis {
        val mime = asset.mimeType.lowercase(Locale.US)
        if (asset.isImageLike()) {
            return heuristicImageAnalysis(asset).copy(
                source = "quick_index",
                runtime = "首轮自动整理",
                analyzedAt = System.currentTimeMillis(),
            )
        }
        if (asset.isDocumentLike()) {
            return heuristicDocumentAnalysis(asset).copy(
                source = "quick_index",
                runtime = "首轮自动整理",
                analyzedAt = System.currentTimeMillis(),
            )
        }
        val name = asset.displayName.lowercase(Locale.US)
        val tags = buildList {
            keywordTag(name, listOf("invoice", "receipt", "发票", "收据"), "电子发票")
            keywordTag(name, listOf("contract", "agreement", "合同", "协议"), "合同")
            keywordTag(name, listOf("id", "passport", "identity", "身份证", "护照"), "证件")
            keywordTag(name, listOf("chat", "wechat", "微信", "聊天", "对话"), "聊天记录")
            keywordTag(name, listOf("voice", "录音", "audio", "m4a", "amr", "wav"), "录音")
            keywordTag(name, listOf("screenshot", "screen", "截图"), "截图")
            if (listOf("invoice", "contract", "id", "passport", "password", "receipt", "发票", "合同", "密码").any { name.contains(it) }) {
                add("需复核")
            }
        }.cleanVisibleTags()
        val privacy = if ("需复核" in tags) "MEDIUM" else "LOW"
        val summary = when {
            mime.startsWith("image/") -> "已完成首轮自动整理；当前先按文件名、时间和基础线索完成图片归类，后续会继续补充更细的内容识别。"
            mime.startsWith("video/") -> "已完成首轮自动整理；后续可继续补充视频内容识别。"
            mime.startsWith("audio/") -> "已完成首轮自动整理；后续可继续补充音频内容识别。"
            mime.contains("pdf") || mime.startsWith("text/") || mime.startsWith("application/") -> buildDocumentAwareSummary(asset.displayName, asset.mimeType, asset.localPath, asset.uri)
            else -> "已完成首轮自动整理。"
        }
        return Analysis(
            tags = tags.ifEmpty {
                if (mime.contains("pdf") || mime.startsWith("text/") || mime.startsWith("application/")) {
                    inferDocumentAwareTags(asset.displayName, asset.mimeType, asset.localPath, asset.uri)
                } else {
                    emptyList()
                }
            },
            privacy = privacy,
            summary = summary,
            source = "quick_index",
            runtime = "首轮自动整理",
            analyzedAt = System.currentTimeMillis(),
        )
    }

    private fun normalizeAnalysis(raw: String, runtime: String): Analysis {
        val payload = runCatching { JSONObject(raw) }.getOrNull()
        if (payload == null) {
            return repairNaturalLanguage(raw, runtime, "mnn_repaired")
                ?: schemaInvalidAnalysis(raw, runtime)
        }
        val tags = payload.optJSONArray("tags").toStringList()
        val isSchemaInvalid = "mnn_schema_invalid" in tags
        if (isSchemaInvalid) {
            val repairText = listOf(
                payload.optString("mnn_raw"),
                payload.optString("mnn_path_raw"),
                payload.optString("summary"),
            ).firstOrNull { it.isMeaningfulModelText() && !it.looksLikePromptEchoText() }.orEmpty()
            return repairNaturalLanguage(repairText, runtime, "mnn_repaired")
                ?: Analysis(
                    tags = tags.ifEmpty { listOf("模型异常", "图片") },
                    privacy = normalizePrivacy(payload.optString("privacy", "MEDIUM")),
                    summary = "本机模型已返回内容，但格式暂时无法直接展示为摘要。",
                    source = "mnn_schema_invalid",
                    runtime = runtime,
                    analyzedAt = System.currentTimeMillis(),
                )
        }
        val normalizedTags = tags.toChineseSemanticTags().ifEmpty { listOf("本地文件") }
        val summary = payload.optString("summary").ifBlank { "已在本机完成整理，但暂无摘要。" }
        val cleanedSummary = if (summary.isMeaningfulUserFacingSummary()) {
            summary.toChineseSummary().take(240)
        } else {
            naturalSummaryFromTags(normalizedTags)
        }
        val sourceHint = payload.optString("source")
        val source = when {
            sourceHint.equals("native_fallback", ignoreCase = true) -> "native_fallback"
            summary.contains("fallback", ignoreCase = true) || summary.contains("heuristic", ignoreCase = true) -> "native_fallback"
            tags.any { it.equals("local_asset", ignoreCase = true) } && payload.length() <= 3 -> "native_fallback"
            else -> "mnn_vlm"
        }
        return Analysis(
            tags = normalizedTags,
            privacy = normalizePrivacy(payload.optString("privacy", "LOW")),
            summary = cleanedSummary,
            source = source,
            runtime = runtime,
            analyzedAt = System.currentTimeMillis(),
        )
    }

    private fun analysisSourceSummary(source: String): String = when (source) {
        "mnn_vlm" -> "真实识别"
        "mnn_repaired" -> "修复后识别"
        "mnn_schema_invalid" -> "格式异常"
        "native_fallback", "kotlin_fallback" -> "首轮自动整理"
        "quick_index" -> "首轮自动整理"
        else -> "未知结果"
    }

    private fun repairNaturalLanguage(text: String, runtime: String, source: String): Analysis? {
        if (!text.isMeaningfulModelText()) return null
        if (text.looksLikePromptEchoText()) return null
        val lower = text.lowercase(Locale.US)
        val highKeywords = listOf(
            "contract", "invoice", "receipt", "bank", "card", "id card", "identity", "passport",
            "password", "credential", "token", "secret", "address", "signature", "medical", "salary",
            "合同", "发票", "收据", "银行", "银行卡", "身份证", "护照", "密码", "验证码", "密钥", "地址", "签名", "病历", "工资",
        )
        val mediumKeywords = listOf(
            "screenshot", "screen", "document", "pdf", "chat", "message", "meeting", "recording", "audio",
            "截图", "屏幕", "文档", "聊天", "消息", "会议", "录音",
        )
        val privacy = when {
            highKeywords.any { lower.contains(it) } -> "HIGH"
            mediumKeywords.any { lower.contains(it) } -> "MEDIUM"
            else -> "LOW"
        }
        val tags = buildList {
            add("mnn_repaired")
            keywordTag(lower, listOf("invoice", "receipt", "发票", "收据"), "电子发票")
            keywordTag(lower, listOf("contract", "合同", "signature", "签名"), "合同")
            keywordTag(lower, listOf("id card", "identity", "passport", "身份证", "护照"), "证件")
            keywordTag(lower, listOf("password", "credential", "token", "secret", "密码", "验证码", "密钥"), "凭据")
            keywordTag(lower, listOf("screenshot", "screen", "截图", "屏幕"), "截图")
            keywordTag(lower, listOf("document", "pdf", "文档"), "文档")
            keywordTag(lower, listOf("photo", "image", "照片"), "相册照片")
            if (containsAnyKeyword(lower, "wechat", "chat", "message", "聊天", "对话")) add("聊天截图")
            if (containsAnyKeyword(lower, "trip", "travel", "风景", "旅游", "景点")) add("风景照片")
            if (size < 3) add(privacy.lowercase(Locale.US) + "_privacy")
        }.cleanVisibleTags().take(6)
        return Analysis(
            tags = tags,
            privacy = privacy,
            summary = summarizeRepairText(text).toChineseSummary(),
            source = source,
            runtime = runtime,
            analyzedAt = System.currentTimeMillis(),
        )
    }

    private fun MutableList<String>.keywordTag(text: String, keywords: List<String>, tag: String) {
        if (keywords.any { text.contains(it) }) add(tag)
    }

    private fun schemaInvalidAnalysis(raw: String, runtime: String): Analysis {
        return Analysis(
            tags = listOf("mnn_schema_invalid"),
            privacy = "MEDIUM",
            summary = "MNN 输出不符合 KernelVault 预期格式。",
            source = "mnn_schema_invalid",
            runtime = runtime,
            analyzedAt = System.currentTimeMillis(),
        )
    }

    private fun String.isMeaningfulModelText(): Boolean {
        val trimmed = trim()
        if (trimmed.length < 12) return false
        val compact = trimmed.filterNot { it.isWhitespace() }
        if (compact.isEmpty()) return false
        val mostCommonRatio = compact.groupingBy { it }.eachCount().values.maxOrNull().orEmptyRatio(compact.length)
        if (mostCommonRatio > 0.68f) return false
        val alphaNumeric = compact.count { it.isLetterOrDigit() }
        return alphaNumeric >= 8 && !trimmed.startsWith("{".repeat(6))
    }

    private fun Int?.orEmptyRatio(total: Int): Float {
        if (this == null || total <= 0) return 0f
        return this.toFloat() / total.toFloat()
    }

    private fun summarizeRepairText(text: String): String {
        return text
            .replace(Regex("\\s+"), " ")
            .trim()
            .substringBefore('\n')
            .take(180)
            .ifBlank { "模型输出已修复为 KernelVault 结构。" }
    }

    private fun normalizePrivacy(value: String): String {
        return when (value.uppercase(Locale.US)) {
            "HIGH" -> "HIGH"
            "MEDIUM" -> "MEDIUM"
            else -> "LOW"
        }
    }

    private fun List<String>.cleanTags(): List<String> {
        return map { tag ->
            tag.trim()
                .replace(Regex("[`\"'\\[\\]{}()]+"), " ")
                .replace(Regex("[,，;；|/]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }.filter { it.isNotBlank() }
            .distinct()
    }

    private fun List<String>.cleanVisibleTags(): List<String> {
        return cleanTags()
            .filterNot { it in USER_INVISIBLE_TAGS }
            .filterNot { it.looksLikePromptEchoTag() }
            .suppressBroadVisibleTags()
            .distinct()
    }

    private fun List<String>.suppressBroadVisibleTags(): List<String> {
        if (isEmpty()) return this
        val filtered = toMutableList()
        if (filtered.any { it in setOf("聊天截图", "聊天记录", "电子发票", "合同", "证件") }) {
            filtered.removeAll { it == "截图" }
        }
        if (filtered.any { it in setOf("风景照片", "家庭合影") }) {
            filtered.removeAll { it == "相册照片" || it == "照片" }
        }
        return filtered
    }

    private fun List<String>.toChineseSemanticTags(): List<String> {
        return map { tag -> tag.toChineseTag() }
            .cleanVisibleTags()
            .distinct()
    }

    private fun String.toChineseTag(): String {
        val lower = lowercase(Locale.US)
        return when {
            lower in setOf("quick_index", "native_fallback", "kotlin_fallback") -> "快速整理"
            lower in setOf("image", "photo") -> "照片"
            lower == "screenshot" -> "截图"
            lower == "video" -> "视频"
            lower == "audio" -> "音频"
            lower == "document" -> "文档"
            lower == "local_asset" -> "本地文件"
            lower == "needs_review" -> "需复核"
            lower == "mnn_schema_invalid" -> "模型异常"
            lower.contains("battle report") || lower.contains("match result") || lower.contains("game result") || lower.contains("victory") || lower.contains("defeat") || lower.contains("game screenshot") || lower.contains("游戏") || lower.contains("战报") || lower.contains("对战") || lower.contains("胜负") || lower.contains("阵容") || lower.contains("角色") -> "游戏截图"
            lower.contains("invoice") || lower.contains("receipt") || lower.contains("bill") || lower.contains("voucher") || lower.contains("payment proof") || lower.contains("发票") || lower.contains("收据") || lower.contains("票据") || lower.contains("报销") || lower.contains("付款凭证") || lower.contains("支付凭证") || lower.contains("订单") || lower.contains("税额") -> "电子发票"
            lower.contains("contract") || lower.contains("agreement") || lower.contains("nda") || lower.contains("purchase order") || lower.contains("合同") || lower.contains("协议") || lower.contains("采购单") || lower.contains("甲方") || lower.contains("乙方") || lower.contains("签署") || lower.contains("签约") -> "合同"
            lower.contains("chat") || lower.contains("wechat") || lower.contains("message") || lower.contains("conversation") || lower.contains("qq") || lower.contains("dingtalk") || lower.contains("聊天") || lower.contains("对话") || lower.contains("群聊") || lower.contains("企业微信") || lower.contains("钉钉") -> "聊天截图"
            lower.contains("recording") || lower.contains("voice") || lower.contains("memo") || lower.contains("录音") -> "录音"
            lower.contains("report") || lower.contains("报告") || lower.contains("方案") || lower.contains("总结") -> "报告"
            lower.contains("resume") || lower.contains("cv") || lower.contains("简历") -> "简历"
            lower.contains("bank") || lower.contains("statement") || lower.contains("流水") || lower.contains("账单") || lower.contains("对账") || lower.contains("转账") || lower.contains("支付") -> "财务资料"
            lower.contains("meeting") || lower.contains("minutes") || lower.contains("会议") || lower.contains("纪要") -> "会议资料"
            lower.contains("passport") || lower.contains("identity") || lower.contains("id card") || lower.contains("身份证") || lower.contains("护照") || lower.contains("驾驶证") || lower.contains("学生证") || lower.contains("营业执照") -> "证件"
            lower.contains("certificate") || lower.contains("certification") || lower.contains("license") || lower.contains("证明") || lower.contains("证书") || lower.contains("资质") || lower.contains("授权书") -> "证书资料"
            lower.contains("password") || lower.contains("credential") || lower.contains("token") || lower.contains("secret") || lower.contains("密码") -> "凭据"
            lower.contains("screenshot") || lower.contains("截图") || lower.contains("screen") -> "截图"
            lower.contains("family") || lower.contains("kids") || lower.contains("baby") || lower.contains("家庭") || lower.contains("宝宝") -> "家庭合影"
            lower.contains("trip") || lower.contains("travel") || lower.contains("landscape") || lower.contains("scenery") || lower.contains("mountain") || lower.contains("sea") || lower.contains("sunset") || lower.contains("skyline") || lower.contains("风景") || lower.contains("风景照") || lower.contains("旅游") || lower.contains("景点") || lower.contains("山水") || lower.contains("日落") -> "风景照片"
            lower.contains("camera") || lower.contains("dcim") || lower.contains("album") || lower.contains("相册") -> "相册照片"
            else -> lower
        }
    }

    private fun String.toChineseSummary(): String {
        return replace("Indexed locally", "已在本机整理")
            .replace("no summary", "暂无摘要")
            .replace("Model output was repaired into KernelVault schema.", "模型输出已修复为 KernelVault 结构。")
            .replace("MNN produced output, but it did not satisfy KernelVault JSON schema.", "MNN 输出不符合 KernelVault 预期格式。")
            .replace("Indexed with Kotlin fallback because native analysis failed.", "原生分析失败，已切换为 Kotlin 回退整理。")
            .replace("Indexed locally with no summary.", "已在本机整理，但暂无摘要。")
            .replace("Potential receipt or invoice. Good candidate for local semantic extraction.", "疑似票据或发票，已建议作为本地语义整理重点。")
            .replace("Potential sensitive document. Keep local and index before sharing.", "疑似敏感文档，建议仅保留本地并先完成索引整理。")
            .replace("Potential credential or verification-code content detected locally. Review before sharing.", "疑似包含凭据或验证码内容，分享前请先复核。")
            .ifBlank { "已在本机整理。" }
    }

    private fun String.looksLikePromptEchoText(): Boolean {
        val lower = lowercase(Locale.US)
        val markers = listOf(
            "analyze the request",
            "**role:**",
            "role:",
            "**input:**",
            "input:",
            "**output:**",
            "output:",
            "kernelvault",
            "privacy indexer",
            "valid json",
            "json object",
            "asset_name",
            "mime_type",
            "local_path",
            "schema",
            "task:",
            "instruction",
            "use exactly three fields",
            "tags, summary, privacy",
            "do not use markdown",
            "不要解释",
            "不要复述任务",
        )
        val markerHits = markers.count { lower.contains(it) }
        val markdownOrPlan = contains("**") || Regex("^\\s*\\d+[.)]\\s+", RegexOption.MULTILINE).containsMatchIn(this)
        return markerHits >= 2 || (markerHits >= 1 && markdownOrPlan)
    }

    private fun String.looksLikePromptEchoTag(): Boolean {
        val lower = trim().lowercase(Locale.US)
        if (lower.length > 18 && lower.any { it == ':' || it == '{' || it == '}' || it == '*' }) return true
        return lower in setOf(
            "kernelvault",
            "json",
            "role",
            "input",
            "output",
            "summary",
            "privacy",
            "tags",
            "analyze",
            "request",
            "valid json",
            "privacy indexer",
        ) || lower.contains("asset_name") ||
            lower.contains("mime_type") ||
            lower.contains("local_path") ||
            lower.contains("kernelvault") ||
            lower.contains("json object")
    }

    private fun Analysis.normalizeForAsset(asset: VaultAsset): Analysis {
        val fallback = when {
            asset.isDocumentLike() -> heuristicDocumentAnalysis(asset)
            asset.isImageLike() -> heuristicImageAnalysis(asset)
            else -> null
        }
        val normalizedTags = buildList {
            addAll(tags)
            if (analysisLooksLikeFallback()) {
                fallback?.tags?.forEach { add(it) }
            }
        }
            .toChineseSemanticTags()
            .ifEmpty { fallback?.tags.orEmpty() }
            .take(MAX_VISIBLE_AI_TAGS)
        val normalizedSummary = when {
            summary.isMeaningfulUserFacingSummary() -> summary.toChineseSummary().take(240)
            fallback != null -> fallback.summary
            normalizedTags.isNotEmpty() -> "已完成本地整理，当前先根据“${normalizedTags.take(2).joinToString("、")}”生成首轮摘要。"
            asset.isImageLike() -> "已完成本地整理，当前图片已生成首轮语义标签。"
            else -> "已在本机整理，但暂无可展示摘要。"
        }
        return copy(
            tags = normalizedTags,
            summary = normalizedSummary,
            privacy = normalizePrivacy(privacy),
        )
    }

    private fun Analysis.analysisLooksLikeFallback(): Boolean {
        val lowerSummary = summary.lowercase(Locale.US)
        val lowerRuntime = runtime.lowercase(Locale.US)
        val lowerSource = source.lowercase(Locale.US)
        return lowerSource in setOf("quick_index", "native_fallback", "kotlin_fallback") ||
            lowerSummary.contains("native fallback") ||
            lowerSummary.contains("quick index") ||
            lowerSummary.contains("首轮自动整理") ||
            lowerRuntime.contains("首轮自动整理")
    }

    private fun heuristicDocumentAnalysis(asset: VaultAsset): Analysis {
        val extractedText = extractDocumentText(asset.displayName, asset.mimeType, asset.localPath, asset.uri)
        val rawHints = buildList {
            add(asset.displayName)
            add(asset.localPath)
            add(asset.documentId.substringAfterLast('/'))
            add(asset.sourceId)
            add(asset.uri.substringAfterLast('/'))
            add(extractedText.take(6000))
        }.joinToString(" ")
        val lower = rawHints.lowercase(Locale.US)
        val tags = buildList {
            keywordTag(lower, listOf("invoice", "receipt", "bill", "voucher", "payment proof", "发票", "收据", "票据", "付款", "付款凭证", "支付凭证", "订单", "开票", "税额", "价税", "纳税人识别号"), "电子发票")
            keywordTag(lower, listOf("contract", "agreement", "purchase order", "合同", "协议", "采购", "采购单", "甲方", "乙方", "签署", "签约", "补充协议"), "合同")
            keywordTag(lower, listOf("report", "报告", "方案", "总结"), "报告")
            keywordTag(lower, listOf("resume", "cv", "简历"), "简历")
            keywordTag(lower, listOf("chat", "message", "wechat", "qq", "dingtalk", "聊天", "对话", "群聊", "消息记录", "会话", "企业微信", "钉钉"), "聊天记录")
            keywordTag(lower, listOf("bank", "账单", "流水", "对账", "余额", "转账", "支付"), "财务资料")
            keywordTag(lower, listOf("id", "identity", "passport", "id card", "身份证", "护照", "公民身份号码", "驾驶证", "学生证"), "证件")
            keywordTag(lower, listOf("certificate", "certification", "license", "证明", "证书", "资质", "授权书"), "证书资料")
            keywordTag(lower, listOf("meeting", "minutes", "会议", "纪要"), "会议资料")
            keywordTag(lower, listOf("voice", "录音", "audio", "amr", "m4a", "wav"), "录音")
            keywordTag(lower, listOf("credential", "token", "secret", "password", "验证码", "密码", "密钥"), "凭据")
        }.cleanVisibleTags().take(MAX_VISIBLE_AI_TAGS)
        val summary = buildDocumentHeuristicSummary(tags, extractedText)
        val privacy = when {
            tags.any { it in setOf("电子发票", "合同", "财务资料", "证件", "凭据") } -> "HIGH"
            tags.any { it in setOf("聊天记录", "会议资料", "报告", "简历", "录音") } -> "MEDIUM"
            else -> "LOW"
        }
        return Analysis(
            tags = tags,
            privacy = privacy,
            summary = summary,
            source = "quick_index",
            runtime = "文档首轮摘要",
            analyzedAt = System.currentTimeMillis(),
        )
    }

    private fun heuristicImageAnalysis(asset: VaultAsset): Analysis {
        val rawHints = buildList {
            add(asset.displayName)
            add(asset.localPath)
            add(asset.sourceId)
            add(asset.documentId)
            add(asset.uri.substringAfterLast('/'))
        }.joinToString(" ")
        val lower = rawHints.lowercase(Locale.US)
        val tags = buildList {
            keywordTag(lower, listOf("screenshot", "screen", "screenshots", "截图", "截屏"), "截图")
            keywordTag(lower, listOf("wechat", "微信", "chat", "message", "conversation", "聊天", "qq", "企业微信", "dingtalk"), "聊天截图")
            keywordTag(lower, listOf("invoice", "receipt", "bill", "voucher", "payment proof", "发票", "收据", "票据", "付款凭证", "支付凭证", "订单"), "电子发票")
            keywordTag(lower, listOf("contract", "agreement", "purchase order", "合同", "协议", "采购单", "签署", "签约"), "合同")
            keywordTag(lower, listOf("id", "identity", "passport", "id card", "身份证", "护照", "驾驶证", "学生证"), "证件")
            keywordTag(lower, listOf("certificate", "certification", "license", "证明", "证书", "资质", "授权书"), "证书资料")
            keywordTag(lower, listOf("game", "battle", "match", "victory", "defeat", "rank", "游戏", "手游", "战报", "对战", "胜利", "失败", "胜", "平", "阵容", "角色", "等级"), "游戏截图")
            keywordTag(lower, listOf("family", "kids", "baby", "家庭", "孩子", "宝宝"), "家庭合影")
            keywordTag(lower, listOf("trip", "travel", "landscape", "scenery", "skyline", "sunset", "风景", "风景照", "旅游", "景点", "山水", "日落"), "风景照片")
            keywordTag(lower, listOf("camera", "img_", "dsc_", "photo", "dcim"), "相册照片")
        }.cleanVisibleTags().take(MAX_VISIBLE_AI_TAGS)
        val summary = when {
            "聊天截图" in tags -> "已完成本地整理，当前判断这是一张聊天或界面截图。"
            "电子发票" in tags -> "已完成本地整理，当前判断这张图片更像票据或发票截图。"
            "合同" in tags -> "已完成本地整理，当前判断这张图片更像合同或协议截图。"
            "证件" in tags -> "已完成本地整理，当前判断这张图片可能涉及证件内容。"
            "证书资料" in tags -> "已完成本地整理，当前判断这张图片更像证书或证明资料。"
            "游戏截图" in tags -> "这是一张游戏界面截图，画面包含对战记录、胜负结果、角色阵容或等级等信息，适合作为游戏战报留存。"
            "家庭合影" in tags -> "已完成本地整理，当前判断这张图片更像家庭或人物合影。"
            "风景照片" in tags -> "已完成本地整理，当前判断这张图片更像风景记录。"
            "相册照片" in tags -> "已完成本地整理，当前判断这更像相册中的实拍照片。"
            "截图" in tags -> "已完成本地整理，当前更像一张手机截图。"
            else -> "已完成本地整理，当前图片已生成首轮语义标签。"
        }
        val privacy = when {
            tags.any { it in setOf("电子发票", "合同", "证件") } -> "HIGH"
            tags.any { it in setOf("证书资料") } -> "MEDIUM"
            tags.any { it in setOf("聊天截图", "家庭合影", "风景照片") } -> "MEDIUM"
            else -> "LOW"
        }
        return Analysis(
            tags = tags,
            privacy = privacy,
            summary = summary,
            source = "quick_index",
            runtime = "图片首轮标签",
            analyzedAt = System.currentTimeMillis(),
        )
    }

    private fun selectVisibleAiTargets(assets: List<VaultAsset>, limit: Int): Set<Long> {
        if (limit <= 0) return emptySet()
        return assets.asSequence()
            .filter { it.shouldRunVisibleAiAnalysis() }
            .filter { it.visibleAiPriority() >= FOREGROUND_VISIBLE_AI_MIN_PRIORITY }
            .sortedWith(
                compareByDescending<VaultAsset> { it.visibleAiPriority() }
                    .thenByDescending { it.lastSeenAt }
                    .thenBy { it.displayName.lowercase(Locale.US) },
            )
            .take(limit)
            .map { it.id }
            .toSet()
    }

    private fun VaultAsset.visibleAiPriority(): Int {
        val lower = listOf(displayName, mimeType, localPath, uri, sourceId, documentId)
            .joinToString(" ")
            .lowercase(Locale.US)
        return when {
            isDocumentLike() && containsAnyKeyword(
                lower,
                "invoice", "receipt", "发票", "收据", "contract", "agreement", "合同", "协议",
                "id", "identity", "passport", "身份证", "护照", "resume", "cv", "简历",
                "bank", "账单", "流水", "采购",
            ) -> 5
            isImageLike() && containsAnyKeyword(
                lower,
                "invoice", "receipt", "发票", "收据", "wechat", "聊天", "message",
                "screenshot", "截图", "screen", "id", "identity", "passport", "身份证", "护照",
            ) -> 4
            isImageLike() && containsAnyKeyword(lower, "trip", "travel", "风景", "旅游", "景点") -> 4
            isDocumentLike() -> 3
            isImageLike() -> 2
            else -> 1
        }
    }

    private fun mediaAnalysisBudget(assetCount: Int): Int {
        if (assetCount <= 0) return 0
        if (assetCount > FOREGROUND_VISIBLE_AI_SCAN_LIMIT) return 0
        return minOf(assetCount, FOREGROUND_VISIBLE_AI_BUDGET)
    }

    private fun VaultAsset.shouldRunVisibleAiAnalysis(): Boolean {
        return isImageLike() || isDocumentLike()
    }

    private fun VaultAsset.isImageLike(): Boolean = mimeType.lowercase(Locale.US).startsWith("image/")

    private fun VaultAsset.isDocumentLike(): Boolean {
        val lower = mimeType.lowercase(Locale.US)
        return lower.contains("pdf") || lower.startsWith("text/") || lower.startsWith("application/")
    }

    private fun containsAnyKeyword(text: String, vararg keywords: String): Boolean {
        return keywords.any { text.contains(it.lowercase(Locale.US)) }
    }

    private fun String.isMeaningfulUserFacingSummary(): Boolean {
        val trimmed = trim()
        if (trimmed.isBlank()) return false
        if (trimmed.length < 8) return false
        if (trimmed.looksLikePromptEchoText()) return false
        val lower = trimmed.lowercase(Locale.US)
        return listOf(
            "indexed locally with no summary",
            "indexed with kotlin fallback",
            "native fallback:",
            "local asset indexed with private cached",
            "ready for qwen-vl",
            "private mnn_models",
            "mnn 输出不符合",
            "quickly indexed",
            "后续可补充",
            "已完成首轮自动整理",
            "当前文件已准备好进入后续本机 ai 深度识别",
            "当前仅根据已授权元数据建立本机索引",
            "当前先按文件名、时间和基础线索",
            "当前图片已生成首轮语义标签",
            "当前 pdf 已生成首轮中文摘要",
            "当前文档已生成首轮中文摘要",
        ).none { lower.contains(it) }
    }

    private fun mimeTypeToChineseType(mime: String): String {
        return when {
            mime.startsWith("image/") -> "图片"
            mime.startsWith("video/") -> "视频"
            mime.startsWith("audio/") -> "音频"
            mime.contains("zip") || mime.contains("rar") || mime.contains("7z") -> "压缩包"
            mime.contains("pdf") || mime.startsWith("text/") || mime.startsWith("application/") -> "文档"
            else -> "本地文件"
        }
    }

    private fun inferDocumentAwareTags(displayName: String, mimeType: String, localPath: String, assetUri: String): List<String> {
        val lower = listOf(displayName, localPath, assetUri, mimeType).joinToString(" ").lowercase(Locale.US)
        return buildList {
            keywordTag(lower, listOf("invoice", "receipt", "bill", "voucher", "payment proof", "发票", "收据", "票据", "付款", "付款凭证", "支付凭证", "订单"), "电子发票")
            keywordTag(lower, listOf("contract", "agreement", "purchase order", "合同", "协议", "采购", "采购单", "签署", "签约"), "合同")
            keywordTag(lower, listOf("report", "报告", "方案", "总结"), "报告")
            keywordTag(lower, listOf("resume", "cv", "简历"), "简历")
            keywordTag(lower, listOf("chat", "wechat", "message", "qq", "dingtalk", "聊天", "对话", "群聊", "企业微信", "钉钉"), "聊天记录")
            keywordTag(lower, listOf("bank", "账单", "流水", "对账"), "财务资料")
            keywordTag(lower, listOf("id", "identity", "passport", "身份证", "护照"), "证件")
            keywordTag(lower, listOf("certificate", "certification", "license", "证明", "证书", "资质", "授权书"), "证书资料")
            keywordTag(lower, listOf("meeting", "minutes", "会议", "纪要"), "会议资料")
            keywordTag(lower, listOf("voice", "录音", "audio", "amr", "m4a", "wav"), "录音")
        }.cleanVisibleTags().take(MAX_VISIBLE_AI_TAGS)
    }

    private fun buildDocumentAwareSummary(displayName: String, mimeType: String, localPath: String, assetUri: String): String {
        val extracted = extractDocumentText(displayName, mimeType, localPath, assetUri)
        val text = extracted.trim()
        if (text.isNotBlank()) {
            return summarizeDocumentText(text)
        }
        return when (mimeType.lowercase(Locale.US)) {
            in setOf("application/pdf") -> "已完成本地整理，当前 PDF 已生成首轮中文摘要。"
            else -> "已完成本地整理，当前文档已生成首轮中文摘要。"
        }
    }

    private fun extractDocumentText(displayName: String, mimeType: String, localPath: String, assetUri: String): String {
        val lowerMime = mimeType.lowercase(Locale.US)
        val sourcePath = localPath.takeIf { it.isNotBlank() && File(it).exists() }
        if (sourcePath == null && !lowerMime.isExtractableTextMime() && lowerMime != "application/pdf") {
            return ""
        }
        return runCatching {
            when {
                lowerMime == "application/pdf" -> {
                    openDocumentInputStream(sourcePath, assetUri)?.use { input ->
                        PDDocument.load(input).use { doc ->
                            if (doc.isEncrypted) {
                                runCatching { doc.setAllSecurityToBeRemoved(true) }
                            }
                            PDFTextStripper().getText(doc)
                        }
                    }.orEmpty()
                }
                lowerMime.isExtractableTextMime() -> {
                    readDocumentBytes(sourcePath, assetUri, MAX_DOCUMENT_TEXT_BYTES)
                        ?.let(::decodeBestEffortText)
                        .orEmpty()
                }
                else -> ""
            }
        }.getOrElse { throwable ->
            Log.w(TAG, "Document text extraction failed for $displayName ($mimeType) uri=$assetUri", throwable)
            ""
        }
    }

    private fun String.isExtractableTextMime(): Boolean {
        return startsWith("text/") || this == "application/json" || this == "application/xml"
    }

    private fun openDocumentInputStream(sourcePath: String?, assetUri: String): InputStream? {
        return when {
            sourcePath != null -> File(sourcePath).inputStream()
            assetUri.isBlank() -> null
            else -> appContext.contentResolver.openInputStream(Uri.parse(assetUri))
        }
    }

    private fun readDocumentBytes(sourcePath: String?, assetUri: String, maxBytes: Int): ByteArray? {
        return openDocumentInputStream(sourcePath, assetUri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (total < maxBytes) {
                val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                if (read <= 0) break
                output.write(buffer, 0, read)
                total += read
            }
            output.toByteArray()
        }
    }

    private fun decodeBestEffortText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val candidates = buildList {
            when {
                bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> add(Charsets.UTF_8)
                bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> add(Charsets.UTF_16LE)
                bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> add(Charsets.UTF_16BE)
            }
            add(Charsets.UTF_8)
            add(Charsets.UTF_16LE)
            add(Charsets.UTF_16BE)
            runCatching { add(Charset.forName("GB18030")) }
        }
        return candidates
            .distinct()
            .map { charset -> bytes.toString(charset).normalizeExtractedText() }
            .maxByOrNull { it.decodedTextScore() }
            .orEmpty()
    }

    private fun String.normalizeExtractedText(): String {
        return replace(Regex("\\u0000+"), " ")
            .replace(Regex("[\\u0001-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun String.decodedTextScore(): Int {
        if (isBlank()) return Int.MIN_VALUE
        val cjkOrWord = count { it.isLetterOrDigit() || it in '\u4E00'..'\u9FFF' }
        val replacementPenalty = count { it == '\uFFFD' } * 8
        val symbolPenalty = count { !it.isLetterOrDigit() && !it.isWhitespace() && it !in '\u4E00'..'\u9FFF' } / 2
        return cjkOrWord - replacementPenalty - symbolPenalty
    }

    private fun summarizeDocumentSnippet(text: String): String {
        return text
            .lineSequence()
            .map { it.trim() }
            .filter { it.length >= 4 }
            .map { line -> line.replace(Regex("\\s+"), " ") }
            .take(2)
            .joinToString(" ")
            .take(88)
    }

    private fun buildDocumentHeuristicSummary(tags: List<String>, extractedText: String): String {
        val snippet = summarizeDocumentSnippet(extractedText)
        val prefix = when {
            "电子发票" in tags -> "已完成本地整理，当前判断这份文档更像电子发票。"
            "合同" in tags -> "已完成本地整理，当前判断这份文档更像合同或协议。"
            "证件" in tags -> "已完成本地整理，当前判断这份文档可能涉及证件信息。"
            "证书资料" in tags -> "已完成本地整理，当前判断这份文档更像证书、证明或资质资料。"
            "凭据" in tags -> "已完成本地整理，当前判断这份文档可能包含账号、密码或验证码线索。"
            "财务资料" in tags -> "已完成本地整理，当前判断这份文档更像财务资料。"
            "会议资料" in tags -> "已完成本地整理，当前判断这份文档更像会议资料。"
            "聊天记录" in tags || "聊天截图" in tags -> "已完成本地整理，当前判断这份文档更像聊天记录。"
            tags.isNotEmpty() -> "已完成本地整理，当前判断这份文档主要涉及“${tags.take(2).joinToString("、")}”。"
            else -> "已完成本地整理，当前先按文件名与类型生成首轮文档摘要。"
        }
        return if (snippet.isBlank()) prefix else "$prefix 文本线索：$snippet"
    }

    private fun summarizeDocumentText(text: String): String {
        return text
            .lineSequence()
            .map { it.trim() }
            .filter { it.length >= 4 }
            .map { line -> line.replace(Regex("\\s+"), " ") }
            .take(4)
            .joinToString(" ")
            .take(240)
    }

    private fun Map<String, List<String>>.cleanTagCategories(): Map<String, List<String>> {
        return TAG_CATEGORY_KEYS.associateWith { key ->
            this[key].orEmpty().cleanVisibleTags().take(8)
        }.filterValues { it.isNotEmpty() }
    }

    private fun buildInternalSearchTags(asset: VaultAsset, visibleAiTags: List<String>, legacyTags: List<String> = emptyList()): List<String> {
        val typeTags = buildList {
            val typeLabel = mimeTypeToChineseType(asset.mimeType)
            add(typeLabel)
            when (typeLabel) {
                "图片" -> add("image")
                "视频" -> add("video")
                "音频" -> add("audio")
                "文档" -> add("document")
                "压缩包" -> add("archive")
            }
        }
        return (visibleAiTags + legacyTags + typeTags).cleanTags().take(32)
    }

    private fun migrateLegacyVisibleAiTags(
        displayName: String,
        mimeType: String,
        legacyTags: List<String>,
        summary: String,
    ): List<String> {
        val normalizedLegacy = legacyTags.toChineseSemanticTags()
            .filterNot { it in TYPE_ONLY_VISIBLE_TAGS }
            .take(MAX_VISIBLE_AI_TAGS)
        if (normalizedLegacy.isNotEmpty()) return normalizedLegacy
        val ghostAsset = VaultAsset(
            id = 0L,
            displayName = displayName,
            uri = "",
            mimeType = mimeType,
            sizeBytes = 0L,
            tags = legacyTags,
            privacy = "LOW",
            summary = summary,
        )
        return when {
            ghostAsset.isDocumentLike() -> heuristicDocumentAnalysis(ghostAsset).tags
            ghostAsset.isImageLike() -> heuristicImageAnalysis(ghostAsset).tags
            else -> emptyList()
        }.cleanVisibleTags().take(MAX_VISIBLE_AI_TAGS)
    }

    private fun triggerTagSchemaMigrationIfNeeded() {
        if (tagSchemaMigrationAttempted || tagSchemaMigrationRunning) return
        if (prefs.getBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false) || prefs.getBoolean(KEY_HEAVY_OP_ACTIVE, false)) return
        synchronized(tagSchemaMigrationLock) {
            if (tagSchemaMigrationAttempted || tagSchemaMigrationRunning) return
            tagSchemaMigrationRunning = true
        }
        thread(name = "KernelVaultTagMigration", isDaemon = true) {
            try {
                while (true) {
                    if (prefs.getBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false) || prefs.getBoolean(KEY_HEAVY_OP_ACTIVE, false)) {
                        return@thread
                    }
                    val rows = readDb { readable ->
                        if (!readable.hasColumn("assets", "ai_visible_tags")) return@readDb emptyList<TagMigrationRow>()
                        readable.rawQuery(
                            """
                            SELECT media_id, display_name, mime_type, tags, summary, ai_visible_tags
                            FROM assets
                            WHERE IFNULL(ai_visible_tags, '') = '' OR ai_visible_tags = '[]'
                            LIMIT ?
                            """.trimIndent(),
                            arrayOf(TAG_SCHEMA_MIGRATION_BATCH_SIZE.toString()),
                        ).use { cursor ->
                            buildList {
                                while (cursor.moveToNext()) {
                                    add(
                                        TagMigrationRow(
                                            mediaId = cursor.getLong(0),
                                            displayName = cursor.getStringOrBlank(1),
                                            mimeType = cursor.getStringOrBlank(2),
                                            internalTags = JSONArray(cursor.getStringOrBlank(3).ifBlank { "[]" }).toStringList(),
                                            summary = cursor.getStringOrBlank(4),
                                            existingAiVisibleTags = JSONArray(cursor.getStringOrBlank(5).ifBlank { "[]" }).toStringList(),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    if (rows.isEmpty()) {
                        tagSchemaMigrationAttempted = true
                        return@thread
                    }
                    acquireForegroundWriteGuard("tagSchemaMigration") {
                        writeDb { writable ->
                            writable.beginTransaction()
                            try {
                                rows.forEach { row ->
                                    val aiVisibleTags = row.existingAiVisibleTags.cleanVisibleTags().ifEmpty {
                                        migrateLegacyVisibleAiTags(row.displayName, row.mimeType, row.internalTags, row.summary)
                                    }
                                    val migratedInternalTags = buildInternalSearchTags(
                                        asset = VaultAsset(
                                            id = row.mediaId,
                                            displayName = row.displayName,
                                            uri = "",
                                            mimeType = row.mimeType,
                                            sizeBytes = 0L,
                                            tags = row.internalTags,
                                            privacy = "LOW",
                                            summary = row.summary,
                                        ),
                                        visibleAiTags = aiVisibleTags,
                                        legacyTags = row.internalTags,
                                    )
                                    writable.execSQL(
                                        "UPDATE assets SET tags = ?, ai_visible_tags = ? WHERE media_id = ?",
                                        arrayOf<Any>(
                                            JSONArray(migratedInternalTags).toString(),
                                            JSONArray(aiVisibleTags).toString(),
                                            row.mediaId,
                                        ),
                                    )
                                    refreshSearchIndexes(writable, row.mediaId)
                                }
                                writable.setTransactionSuccessful()
                            } finally {
                                writable.endTransaction()
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Tag schema migration deferred after failure", t)
            } finally {
                synchronized(tagSchemaMigrationLock) {
                    tagSchemaMigrationRunning = false
                }
            }
        }
    }

    private fun Map<String, List<String>>.toJsonObject(): JSONObject {
        return JSONObject().also { json ->
            forEach { (key, tags) -> json.put(key, JSONArray(tags)) }
        }
    }

    private fun JSONObject?.toStringListMap(): Map<String, List<String>> {
        if (this == null) return emptyMap()
        return TAG_CATEGORY_KEYS.associateWith { key ->
            optJSONArray(key).toStringList()
        }.filterValues { it.isNotEmpty() }
    }

    private fun tokenizeForSearch(value: String): List<String> {
        val normalized = value.lowercase(Locale.US)
        val tokens = mutableListOf<String>()
        Regex("[\\p{L}\\p{N}_\\-]{2,}").findAll(normalized).forEach { match ->
            val token = match.value.trim('_', '-')
            if (token.isNotBlank()) tokens += token
            if (token.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } && token.length > 1) {
                token.windowed(2).forEach { tokens += it }
            }
        }
        return tokens.filter { it.length in 2..32 }.take(400)
    }

    private fun cosineSimilarity(left: FloatArray, right: FloatArray): Float {
        if (left.isEmpty() || right.isEmpty()) return 0f
        var sum = 0f
        val size = minOf(left.size, right.size)
        for (index in 0 until size) sum += left[index] * right[index]
        return sum
    }

    private fun String.toFloatVector(): FloatArray {
        if (isBlank()) return FloatArray(0)
        return split(',')
            .mapNotNull { it.toFloatOrNull() }
            .toFloatArray()
    }

    private fun ensureModelTemplate() {
        modelRootDir.mkdirs()
        File(modelRootDir, "qwen-vl").mkdirs()
        if (!templateConfigFile.exists()) {
            templateConfigFile.writeText(
                """
                {
                  "schemaVersion": 1,
                  "businessDomain": "kernelvault_asset_index",
                  "taskType": "multimodal_asset_tagging",
                  "engine": "mnn_llm_vlm",
                  "modelVersion": "kernelvault-qwen-vl-mnn-v1",
                  "llmConfigFile": "qwen-vl/config.json",
                   "runtimeConfig": {
                     "backend_type": "cpu",
                     "thread_num": 4,
                    "precision": "low",
                    "memory": "low",
                    "use_mmap": true,
                    "tmp_path": "mmap_cache",
                    "async": false,
                    "use_template": true,
                    "sampler_type": "greedy",
                    "max_new_tokens": 96,
                    "mllm": {
                      "backend_type": "cpu",
                      "thread_num": 4,
                      "precision": "low",
                      "memory": "low"
                    }
                   },
                   "promptTemplate": "只输出一个合法 JSON，不要解释、不要复述任务、不要 Markdown、不要英文思考过程。格式：{\"tags\":[\"关键词1\",\"关键词2\"],\"summary\":\"2到4句中文详细识别结果\",\"privacy\":\"LOW|MEDIUM|HIGH\"}。tags 只放中文关键词，例如 游戏截图、对战记录、胜负战报、角色阵容、发票、合同、证件、聊天截图、风景照片、证书资料、财务资料；summary 覆盖画面主体、关键信息和归档用途。image=<img>{{asset_path}}</img>"
                 }
                 """.trimIndent(),
                Charsets.UTF_8,
            )
        }
        val runtimeConfig = File(modelRootDir, "qwen-vl/config.json")
        if (!runtimeConfig.exists() || runtimeConfig.length() == 0L) {
            runtimeConfig.parentFile?.mkdirs()
            runtimeConfig.writeText(
                """
                {
                  "llm_model": "llm.mnn",
                  "llm_weight": "llm.mnn.weight",
                  "visual_model": "visual.mnn",
                  "visual_weight": "visual.mnn.weight"
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
        }
    }

    private fun cacheAssetForAnalysis(asset: VaultAsset): CachedAsset {
        assetCacheDir.mkdirs()
        val sourceUri = Uri.parse(asset.uri)
        if (!asset.shouldCacheContentForModel()) {
            return CachedAsset(
                sha256 = asset.fingerprint(),
                localPath = "",
            )
        }
        val extension = asset.displayName.substringAfterLast('.', "").lowercase()
            .takeIf { it.length in 1..8 }
            ?.let { ".$it" }
            ?: ".bin"
        val tempFile = File.createTempFile("asset-", ".tmp", assetCacheDir)
        val digest = MessageDigest.getInstance("SHA-256")
        return runCatching {
            appContext.contentResolver.openInputStream(sourceUri)?.use { input ->
                DigestInputStream(input, digest).use { digestInput ->
                    FileOutputStream(tempFile).use { output -> digestInput.copyTo(output) }
                }
            } ?: error("ContentResolver returned no stream for ${asset.uri}")
            val sha256 = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
            val cachedFile = File(assetCacheDir, "$sha256$extension")
            if (!cachedFile.exists()) {
                tempFile.renameTo(cachedFile)
            } else {
                tempFile.delete()
            }
            if (asset.isImageLike()) {
                val previewFile = File(assetCacheDir, "${sha256}_preview.jpg")
                createImagePreview(cachedFile, previewFile)
                CachedAsset(sha256 = sha256, localPath = if (previewFile.exists()) previewFile.absolutePath else cachedFile.absolutePath)
            } else {
                CachedAsset(sha256 = sha256, localPath = cachedFile.absolutePath)
            }
        }.getOrElse { throwable ->
            tempFile.delete()
            Log.w(TAG, "Could not cache asset for analysis: ${asset.uri}", throwable)
            CachedAsset(
                sha256 = asset.fingerprint(),
                localPath = "",
            )
        }
    }

    private fun createImagePreview(sourceFile: File, previewFile: File) {
        runCatching {
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            val decoded = BitmapFactory.decodeFile(sourceFile.absolutePath, options) ?: return
            val maxEdge = maxOf(decoded.width, decoded.height).coerceAtLeast(1)
            val targetMaxEdge = 768
            val scale = if (maxEdge > targetMaxEdge) targetMaxEdge.toFloat() / maxEdge.toFloat() else 1f
            val width = maxOf(1, (decoded.width * scale).toInt())
            val height = maxOf(1, (decoded.height * scale).toInt())
            val scaled = if (width != decoded.width || height != decoded.height) {
                Bitmap.createScaledBitmap(decoded, width, height, true)
            } else {
                decoded
            }
            previewFile.outputStream().use { output ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, output)
            }
            if (scaled !== decoded) {
                scaled.recycle()
            }
            decoded.recycle()
        }.onFailure {
            Log.w(TAG, "Could not create image preview for model input: ${sourceFile.absolutePath}", it)
        }
    }

    private fun VaultAsset.shouldCacheContentForModel(): Boolean {
        if (sizeBytes <= 0L) return true
        val mime = mimeType.lowercase()
        val isSupportedContent = mime.startsWith("image/") ||
            mime.startsWith("text/") ||
            mime == "application/pdf" ||
            mime == "application/json" ||
            mime == "application/xml"
        return isSupportedContent && sizeBytes <= MAX_MODEL_CACHE_BYTES
    }

    private fun sha256Text(value: String): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private data class Analysis(
        val tags: List<String>,
        val privacy: String,
        val summary: String,
        val source: String,
        val runtime: String,
        val analyzedAt: Long,
    )

    private data class CachedAsset(
        val sha256: String,
        val localPath: String,
    )

    private data class PreservedAnalysis(
        val analysis: Analysis,
        val localPath: String,
    )

    private data class TagMigrationRow(
        val mediaId: Long,
        val displayName: String,
        val mimeType: String,
        val internalTags: List<String>,
        val summary: String,
        val existingAiVisibleTags: List<String>,
    )

    private interface LocalEmbeddingProvider {
        val modelId: String
        val vectorDimensions: Int
        val semanticCandidateLimit: Int
        val semanticScoreThreshold: Float

        fun embedText(text: String): FloatArray

        fun encode(vector: FloatArray): String {
            return vector.joinToString(",") { "%.4f".format(Locale.US, it) }
        }
    }

    private class HashEmbeddingProvider : LocalEmbeddingProvider {
        override val modelId: String = LOCAL_EMBEDDING_MODEL_HASH_V1
        override val vectorDimensions: Int = LOCAL_EMBEDDING_DIM_HASH_V1
        override val semanticCandidateLimit: Int = 180
        override val semanticScoreThreshold: Float = 0.18f

        override fun embedText(text: String): FloatArray {
            val terms = tokenizeForEmbedding(text)
            val vector = FloatArray(vectorDimensions)
            terms.forEach { term ->
                val hash = term.hashCode()
                val index = kotlin.math.abs(hash % vectorDimensions)
                val sign = if ((hash ushr 7) and 1 == 0) 1f else -1f
                vector[index] += sign
            }
            val norm = kotlin.math.sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
            if (norm > 0f) {
                for (index in vector.indices) vector[index] /= norm
            }
            return vector
        }

        private fun tokenizeForEmbedding(value: String): List<String> {
            val normalized = value.lowercase(Locale.US)
            val tokens = mutableListOf<String>()
            Regex("[\\p{L}\\p{N}_\\-]{2,}").findAll(normalized).forEach { match ->
                val token = match.value.trim('_', '-')
                if (token.isNotBlank()) tokens += token
                if (token.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } && token.length > 1) {
                    token.windowed(2).forEach { tokens += it }
                }
            }
            return tokens.filter { it.length in 2..32 }.take(400)
        }
    }

    private class MnnEmbeddingProvider(
        private val configFile: File,
        private val fallbackProvider: LocalEmbeddingProvider = HashEmbeddingProvider(),
    ) : LocalEmbeddingProvider {
        private val inspectPayload: JSONObject = runCatching {
            JSONObject(KernelVaultNativeBridge.inspectEmbeddingModel(configFile.absolutePath))
        }.getOrElse { JSONObject() }

        val isReady: Boolean = inspectPayload.optString("status") == "ready"

        override val modelId: String = inspectPayload.optString("modelId").ifBlank { LOCAL_EMBEDDING_MODEL_NATIVE_V1 }
        override val vectorDimensions: Int = inspectPayload.optInt("vectorDimensions", LOCAL_EMBEDDING_DIM_NATIVE_FALLBACK)
        override val semanticCandidateLimit: Int = 240
        override val semanticScoreThreshold: Float = 0.24f

        override fun embedText(text: String): FloatArray {
            if (!isReady) return fallbackProvider.embedText(text)
            val payload = runCatching {
                JSONObject(KernelVaultNativeBridge.embedText(configFile.absolutePath, text))
            }.getOrElse {
                return fallbackProvider.embedText(text)
            }
            if (payload.optString("status") != "ready") {
                return fallbackProvider.embedText(text)
            }
            val vector = parseVector(payload.optJSONArray("vector"))
            return if (vector.isNotEmpty()) vector else fallbackProvider.embedText(text)
        }

        private fun parseVector(vector: JSONArray?): FloatArray {
            if (vector == null || vector.length() == 0) return FloatArray(0)
            return FloatArray(vector.length()) { index -> vector.optDouble(index, 0.0).toFloat() }
        }
    }

    enum class AssetFilter {
        All,
        High,
        Medium,
        Low,
        Images,
        Videos,
        Audio,
        Documents,
        Archives,
        HighUnreviewed,
        MediumUnreviewed,
        VaultInbox,
        VaultManual,
        Quarantine,
        VaultImages,
        VaultVideos,
        VaultAudio,
        VaultDocuments,
        VaultArchives;

        fun whereClause(): String {
            fun risk(level: String) = "COALESCE(NULLIF(user_privacy, ''), privacy) = '$level'"
            fun vaultScope() = "(${risk("HIGH")} OR ${risk("MEDIUM")} OR user_tags LIKE '%vault%' OR user_tags LIKE '%quarantine%')"
            fun archives() =
                "mime_type IN ('application/zip', 'application/vnd.rar', 'application/x-7z-compressed') " +
                    "OR lower(display_name) LIKE '%.zip' OR lower(display_name) LIKE '%.rar' OR lower(display_name) LIKE '%.7z'"
            fun documents() =
                "(source IN ('saf', 'saf_tree') OR mime_type LIKE 'application/%' OR mime_type LIKE 'text/%') " +
                    "AND NOT (${archives()})"
            val condition = when (this) {
                All -> ""
                High -> risk("HIGH")
                Medium -> risk("MEDIUM")
                Low -> risk("LOW")
                Images -> "mime_type LIKE 'image/%'"
                Videos -> "mime_type LIKE 'video/%'"
                Audio -> "mime_type LIKE 'audio/%'"
                Documents -> documents()
                Archives -> archives()
                HighUnreviewed -> "${risk("HIGH")} AND reviewed = 0"
                MediumUnreviewed -> "${risk("MEDIUM")} AND reviewed = 0"
                VaultInbox -> "reviewed = 0 AND ${vaultScope()}"
                VaultManual -> "user_tags LIKE '%vault%'"
                Quarantine -> "user_tags LIKE '%quarantine%'"
                VaultImages -> "mime_type LIKE 'image/%' AND ${vaultScope()}"
                VaultVideos -> "mime_type LIKE 'video/%' AND ${vaultScope()}"
                VaultAudio -> "mime_type LIKE 'audio/%' AND ${vaultScope()}"
                VaultDocuments -> "(${documents()}) AND ${vaultScope()}"
                VaultArchives -> "(${archives()}) AND ${vaultScope()}"
            }
            return if (condition.isBlank()) {
                "WHERE exists_state = 'present'"
            } else {
                "WHERE exists_state = 'present' AND ($condition)"
            }
        }
    }

    private class VaultDb(context: Context) : SQLiteOpenHelper(context, "kernelvault.db", null, 7) {
        @Volatile
        var hasFts: Boolean = false
            private set

        init {
            // WAL lets the foreground UI keep reading a consistent snapshot while a long
            // scan/maintenance write transaction is in flight, and stops the two writers
            // (foreground scan + WorkManager) from hitting "database is locked" on journal_mode.
            setWriteAheadLoggingEnabled(true)
        }

        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            // Wait instead of failing immediately when the other connection holds the write lock.
            // PRAGMA busy_timeout returns a row, so it must go through rawQuery, not execSQL.
            db.rawQuery("PRAGMA busy_timeout = 8000", null).use { it.moveToFirst() }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE assets(
                    media_id INTEGER PRIMARY KEY,
                    display_name TEXT NOT NULL,
                    uri TEXT NOT NULL,
                    mime_type TEXT NOT NULL,
                    size_bytes INTEGER NOT NULL,
                    tags TEXT NOT NULL,
                    ai_visible_tags TEXT NOT NULL DEFAULT '[]',
                    privacy TEXT NOT NULL,
                    summary TEXT NOT NULL,
                    reviewed INTEGER NOT NULL DEFAULT 0,
                    source TEXT NOT NULL DEFAULT 'mediastore',
                    indexed_at INTEGER NOT NULL DEFAULT 0,
                    asset_hash TEXT NOT NULL DEFAULT '',
                    local_path TEXT NOT NULL DEFAULT '',
                    analysis_source TEXT NOT NULL DEFAULT '',
                    analysis_runtime TEXT NOT NULL DEFAULT '',
                    analyzed_at INTEGER NOT NULL DEFAULT 0,
                    source_id TEXT NOT NULL DEFAULT '',
                    document_id TEXT NOT NULL DEFAULT '',
                    exists_state TEXT NOT NULL DEFAULT 'present',
                    last_seen_at INTEGER NOT NULL DEFAULT 0,
                    user_tags TEXT NOT NULL DEFAULT '[]',
                    user_hidden_tags TEXT NOT NULL DEFAULT '[]',
                    user_privacy TEXT NOT NULL DEFAULT '',
                    user_note TEXT NOT NULL DEFAULT '',
                    user_summary TEXT NOT NULL DEFAULT '',
                    tag_categories TEXT NOT NULL DEFAULT '{}',
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            createSourceTables(db)
            createSearchIndexTables(db)
            createFtsIfAvailable(db)
            db.execSQL("CREATE INDEX idx_assets_privacy ON assets(privacy)")
            db.execSQL("CREATE INDEX idx_assets_name ON assets(display_name)")
            db.execSQL("CREATE INDEX idx_assets_reviewed ON assets(reviewed)")
            db.execSQL("CREATE INDEX idx_assets_hash ON assets(asset_hash)")
            db.execSQL("CREATE INDEX idx_assets_source_id ON assets(source_id)")
            db.execSQL("CREATE INDEX idx_assets_exists_state ON assets(exists_state)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE assets ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE assets ADD COLUMN source TEXT NOT NULL DEFAULT 'mediastore'")
                db.execSQL("ALTER TABLE assets ADD COLUMN indexed_at INTEGER NOT NULL DEFAULT 0")
                createFtsIfAvailable(db)
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_assets_reviewed ON assets(reviewed)")
            }
            if (oldVersion < 3) {
                db.execSQL("ALTER TABLE assets ADD COLUMN asset_hash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN local_path TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_assets_hash ON assets(asset_hash)")
            }
            if (oldVersion < 4) {
                db.execSQL("ALTER TABLE assets ADD COLUMN analysis_source TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN analysis_runtime TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN analyzed_at INTEGER NOT NULL DEFAULT 0")
            }
            if (oldVersion < 5) {
                db.execSQL("ALTER TABLE assets ADD COLUMN source_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN document_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN exists_state TEXT NOT NULL DEFAULT 'present'")
                db.execSQL("ALTER TABLE assets ADD COLUMN last_seen_at INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE assets ADD COLUMN user_tags TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE assets ADD COLUMN user_hidden_tags TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE assets ADD COLUMN user_privacy TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN user_note TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_assets_source_id ON assets(source_id)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_assets_exists_state ON assets(exists_state)")
                createSourceTables(db)
            }
            if (oldVersion < 6) {
                db.execSQL("ALTER TABLE assets ADD COLUMN user_summary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE assets ADD COLUMN tag_categories TEXT NOT NULL DEFAULT '{}'")
                createSearchIndexTables(db)
            }
            if (oldVersion < 7) {
                db.execSQL("ALTER TABLE assets ADD COLUMN ai_visible_tags TEXT NOT NULL DEFAULT '[]'")
            }
        }

        override fun onOpen(db: SQLiteDatabase) {
            super.onOpen(db)
            hasFts = tableExists(db, "assets_fts")
        }

        private fun createFtsIfAvailable(db: SQLiteDatabase) {
            hasFts = runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS assets_fts USING fts5(
                        display_name,
                        tags,
                        summary,
                        mime_type,
                        content=''
                    )
                    """.trimIndent(),
                )
                true
            }.getOrElse { throwable ->
                if (throwable is SQLiteException && throwable.message?.contains("no such module: fts5") == true) {
                    Log.w(TAG, "Device SQLite has no FTS5 module; using LIKE search fallback.")
                    false
                } else {
                    throw throwable
                }
            }
        }

        private fun createSourceTables(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS scan_sources(
                    source_id TEXT PRIMARY KEY,
                    label TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    uri TEXT NOT NULL DEFAULT '',
                    permission_mode TEXT NOT NULL,
                    status TEXT NOT NULL,
                    last_scan_at INTEGER NOT NULL DEFAULT 0,
                    asset_count INTEGER NOT NULL DEFAULT 0,
                    detail TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS source_directories(
                    directory_id TEXT PRIMARY KEY,
                    source_id TEXT NOT NULL,
                    tree_uri TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    status TEXT NOT NULL,
                    asset_count INTEGER NOT NULL DEFAULT 0,
                    missing_count INTEGER NOT NULL DEFAULT 0,
                    last_seen_at INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_scan_sources_kind ON scan_sources(kind)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_source_directories_source ON source_directories(source_id)")
        }

        private fun createSearchIndexTables(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS asset_terms(
                    asset_id INTEGER NOT NULL,
                    term TEXT NOT NULL,
                    weight REAL NOT NULL DEFAULT 1,
                    PRIMARY KEY(asset_id, term)
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS asset_vectors(
                    asset_id INTEGER PRIMARY KEY,
                    vector TEXT NOT NULL,
                    model TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_asset_terms_term ON asset_terms(term)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_asset_vectors_model ON asset_vectors(model)")
        }

        private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
            return db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { cursor ->
                cursor.moveToFirst()
            }
        }
    }

    private fun ContentResolver.takePersistableReadPermissionIfPossible(uri: Uri) {
        runCatching {
            takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun ContentResolver.takePersistableTreeReadPermissionIfPossible(uri: Uri) {
        runCatching {
            takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun ContentResolver.describeUri(uri: Uri): VaultAsset {
        var name = uri.lastPathSegment ?: "document"
        var mime = getType(uri).orEmpty()
        var size = 0L
        query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) name = cursor.getString(nameIndex).orEmpty().ifBlank { name }
                    if (sizeIndex >= 0) size = cursor.getLong(sizeIndex)
                }
            }
        if (mime.isBlank()) mime = "application/octet-stream"
        return VaultAsset(
            id = stableNegativeId(uri),
            displayName = name,
            uri = uri.toString(),
            mimeType = mime,
            sizeBytes = size,
            tags = emptyList(),
            privacy = "LOW",
            summary = "",
            source = "saf",
        )
    }

    private fun SQLiteDatabase.exportTable(tableName: String): JSONArray {
        if (!hasTable(tableName)) return JSONArray()
        val columns = tableColumns(tableName)
        return rawQuery("SELECT ${columns.joinToString(", ")} FROM $tableName", emptyArray()).use { cursor ->
            JSONArray().also { rows ->
                while (cursor.moveToNext()) {
                    val row = JSONObject()
                    columns.forEachIndexed { index, column ->
                        when (cursor.getType(index)) {
                            android.database.Cursor.FIELD_TYPE_INTEGER -> row.put(column, cursor.getLong(index))
                            android.database.Cursor.FIELD_TYPE_FLOAT -> row.put(column, cursor.getDouble(index))
                            android.database.Cursor.FIELD_TYPE_NULL -> row.put(column, JSONObject.NULL)
                            else -> row.put(column, cursor.getString(index))
                        }
                    }
                    rows.put(row)
                }
            }
        }
    }

    private fun SQLiteDatabase.importTable(tableName: String, rows: JSONArray): Int {
        if (!hasTable(tableName) || rows.length() == 0) return 0
        val columns = tableColumns(tableName)
        var imported = 0
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val importColumns = columns.filter { column -> row.has(column) && !row.isNull(column) }
            if (importColumns.isEmpty()) continue
            val placeholders = importColumns.joinToString(", ") { "?" }
            val values = importColumns.map { column -> row.get(column) }.toTypedArray()
            execSQL(
                "INSERT OR REPLACE INTO $tableName(${importColumns.joinToString(", ")}) VALUES ($placeholders)",
                values,
            )
            imported += 1
        }
        return imported
    }

    private fun SQLiteDatabase.tableColumns(tableName: String): List<String> {
        return rawQuery("PRAGMA table_info($tableName)", emptyArray()).use { cursor ->
            buildList {
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) add(cursor.getString(nameIndex))
            }
        }
    }

    private fun SQLiteDatabase.hasColumn(tableName: String, columnName: String): Boolean {
        return tableColumns(tableName).any { it == columnName }
    }

    private fun SQLiteDatabase.hasTable(tableName: String): Boolean {
        return rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(tableName)).use { cursor ->
            cursor.moveToFirst()
        }
    }

    private fun encryptBackupPayload(payload: JSONObject, userSecret: String): JSONObject {
        val salt = ByteArray(BACKUP_SALT_BYTES)
        val iv = ByteArray(BACKUP_GCM_IV_BYTES)
        secureRandom.nextBytes(salt)
        secureRandom.nextBytes(iv)
        val key = deriveBackupKey(userSecret, salt)
        val cipher = Cipher.getInstance(BACKUP_CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(BACKUP_GCM_TAG_BITS, iv))
        val plaintext = payload.toString().toByteArray(Charsets.UTF_8)
        val ciphertext = cipher.doFinal(plaintext)
        return JSONObject()
            .put("magic", BACKUP_MAGIC)
            .put("version", BACKUP_VERSION)
            .put("encrypted", true)
            .put("key_mode", BACKUP_KEY_MODE_USER_SECRET)
            .put("cipher", BACKUP_CIPHER)
            .put("kdf", BACKUP_KDF)
            .put("iterations", BACKUP_KDF_ITERATIONS)
            .put("salt", salt.b64())
            .put("iv", iv.b64())
            .put("ciphertext", ciphertext.b64())
            .put("created_at", System.currentTimeMillis())
            .put("note", "KernelVault encrypted index backup. It needs the user password or recovery key and does not include original media files.")
    }

    private fun decryptBackupEnvelope(envelope: JSONObject, userSecret: String): JSONObject {
        if (envelope.optString("magic") != BACKUP_MAGIC || !envelope.optBoolean("encrypted", false)) {
            // Compatibility path for early development JSON backups.
            return envelope
        }
        val version = envelope.optInt("version")
        require(version in 1..BACKUP_VERSION) { "不支持的备份版本：$version" }
        require(envelope.optString("cipher") == BACKUP_CIPHER) { "不支持的备份加密算法" }
        val salt = envelope.getString("salt").fromB64()
        val iv = envelope.getString("iv").fromB64()
        val ciphertext = envelope.getString("ciphertext").fromB64()
        val keyMode = envelope.optString("key_mode").ifBlank { BACKUP_KEY_MODE_DEVICE_LEGACY }
        val secret = when (keyMode) {
            BACKUP_KEY_MODE_USER_SECRET -> {
                require(userSecret.length >= MIN_BACKUP_SECRET_LENGTH) { "请输入导出时设置的备份密码或恢复密钥。" }
                userSecret
            }
            BACKUP_KEY_MODE_DEVICE_LEGACY -> backupPassphrase()
            else -> error("不支持的备份密钥模式：$keyMode")
        }
        val key = deriveBackupKey(secret, salt)
        val cipher = Cipher.getInstance(BACKUP_CIPHER)
        val plaintext = try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(BACKUP_GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (throwable: GeneralSecurityException) {
            throw IllegalArgumentException("备份密码或恢复密钥不正确，无法解密 .kvault。", throwable)
        }
        return JSONObject(String(plaintext, Charsets.UTF_8))
    }

    private fun deriveBackupKey(secret: String, salt: ByteArray): SecretKeySpec {
        val password = secret.toCharArray()
        val spec = PBEKeySpec(password, salt, BACKUP_KDF_ITERATIONS, BACKUP_KEY_BITS)
        val keyBytes = SecretKeyFactory.getInstance(BACKUP_KDF).generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun backupPassphrase(): String {
        val androidId = android.provider.Settings.Secure.getString(
            appContext.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID,
        ).orEmpty()
        return "KernelVault:${appContext.packageName}:$androidId"
    }

    fun debugRunBackupCompatibilitySelfTest(): String {
        val legacyJsonId = -910_001L
        val legacyDeviceId = -910_002L
        val wrongSecretId = -910_003L
        val legacyJsonFile = File(appContext.filesDir, "debug_legacy_plain.kvault")
        val legacyDeviceFile = File(appContext.filesDir, "debug_legacy_device_v1.kvault")
        val wrongSecretFile = File(appContext.filesDir, "debug_wrong_secret_v2.kvault")
        cleanupDebugAssets(legacyJsonId, legacyDeviceId, wrongSecretId)
        try {
            val plainPayload = debugBackupPayload(
                mediaId = legacyJsonId,
                name = "debug-legacy-json.txt",
                privacy = "MEDIUM",
                includeOnlyLegacyColumns = true,
            )
            legacyJsonFile.writeText(plainPayload.toString(), Charsets.UTF_8)
            val importedPlain = importIndexBackup(Uri.fromFile(legacyJsonFile), "")
            require(importedPlain.lastScanNote.contains("1 条")) { "legacy_json_import_note=${importedPlain.lastScanNote}" }
            require(debugAssetExists(legacyJsonId)) { "legacy_json_missing" }

            val devicePayload = debugBackupPayload(
                mediaId = legacyDeviceId,
                name = "debug-device-v1.txt",
                privacy = "HIGH",
                includeOnlyLegacyColumns = false,
            )
            val deviceEnvelope = encryptDebugBackupPayload(
                payload = devicePayload,
                secret = backupPassphrase(),
                version = 1,
                keyMode = BACKUP_KEY_MODE_DEVICE_LEGACY,
            )
            legacyDeviceFile.writeText(deviceEnvelope.toString(), Charsets.UTF_8)
            val importedDevice = importIndexBackup(Uri.fromFile(legacyDeviceFile), "")
            require(importedDevice.lastScanNote.contains("1 条")) { "legacy_device_import_note=${importedDevice.lastScanNote}" }
            require(debugAssetExists(legacyDeviceId)) { "legacy_device_missing" }

            val wrongSecretEnvelope = encryptDebugBackupPayload(
                payload = debugBackupPayload(
                    mediaId = wrongSecretId,
                    name = "debug-wrong-secret.txt",
                    privacy = "LOW",
                    includeOnlyLegacyColumns = false,
                ),
                secret = "correct-secret",
                version = BACKUP_VERSION,
                keyMode = BACKUP_KEY_MODE_USER_SECRET,
            )
            wrongSecretFile.writeText(wrongSecretEnvelope.toString(), Charsets.UTF_8)
            val wrongSecretMessage = runCatching {
                importIndexBackup(Uri.fromFile(wrongSecretFile), "wrong-secret")
                "unexpected_success"
            }.exceptionOrNull()?.message.orEmpty()
            require(wrongSecretMessage.contains("备份密码或恢复密钥不正确")) { "wrong_secret_message=$wrongSecretMessage" }
            return "backup_compat_ok:legacy_json,device_v1,wrong_secret"
        } finally {
            cleanupDebugAssets(legacyJsonId, legacyDeviceId, wrongSecretId)
            legacyJsonFile.delete()
            legacyDeviceFile.delete()
            wrongSecretFile.delete()
        }
    }

    fun debugRunBackgroundBatchSelfTest(): String {
        val mediaId = -920_001L
        cleanupDebugAssets(mediaId)
        writeDb { writable ->
            writable.execSQL(
                """
                INSERT OR REPLACE INTO assets(
                    media_id, display_name, uri, mime_type, size_bytes, tags, privacy, summary,
                    reviewed, source, indexed_at, asset_hash, local_path,
                    analysis_source, analysis_runtime, analyzed_at, source_id, document_id,
                    exists_state, last_seen_at, user_tags, user_hidden_tags, user_privacy, user_note,
                    user_summary, tag_categories, updated_at
                ) VALUES (
                    ?, 'debug-background.txt', 'debug://background', 'text/plain', 12, '["debug"]', 'LOW', 'debug asset',
                    0, 'debug', ?, 'debughash', '',
                    'quick_index', 'debug', ?, '', '',
                    'present', ?, '["codextag"]', '[]', 'HIGH', 'manual override',
                    'manual summary', '{"scene":["debug_scene"],"free":["codextag"]}',
                    ?
                )
                """.trimIndent(),
                arrayOf<Any>(
                    mediaId,
                    System.currentTimeMillis(),
                    System.currentTimeMillis(),
                    System.currentTimeMillis(),
                    System.currentTimeMillis(),
                ),
            )
        }
        val before = debugManualSnapshot(mediaId)
        val previousSettings = maintenanceSettings()
        return try {
            saveMaintenanceSettings(
                BackgroundMaintenanceSettings(
                    enabled = true,
                    chargingOnly = false,
                    wifiOnly = false,
                    idleOnly = false,
                    batteryNotLow = false,
                    storageNotLow = false,
                    paused = false,
                    stopped = false,
                ),
            )
            writeAssets(
                listOf(
                    VaultAsset(
                        id = mediaId,
                        displayName = "debug-background.txt",
                        uri = "debug://background",
                        mimeType = "text/plain",
                        sizeBytes = 12,
                        tags = listOf("debug"),
                        privacy = "LOW",
                        summary = "debug rewrite",
                        source = "debug",
                        lastSeenAt = System.currentTimeMillis(),
                    )
                ),
                deepAnalysisLimit = 0,
            )
            val after = debugManualSnapshot(mediaId)
            require(before == after) { "manual_override_changed:before=$before after=$after" }
            enqueueBackgroundMaintenance(maintenanceSettings(), delaySeconds = 2L)
            "work_batch_ok:manual_override_preserved:$after:queued=true"
        } finally {
            saveMaintenanceSettings(previousSettings)
            cleanupDebugAssets(mediaId)
        }
    }

    fun debugRunPhase3IndexSelfTest(): String {
        val mediaId = -930_001L
        cleanupDebugAssets(mediaId)
        return try {
            writeDb { writable ->
                writable.execSQL(
                    """
                    INSERT OR REPLACE INTO assets(
                        media_id, display_name, uri, mime_type, size_bytes, tags, privacy, summary,
                        reviewed, source, indexed_at, asset_hash, local_path,
                        analysis_source, analysis_runtime, analyzed_at, source_id, document_id,
                        exists_state, last_seen_at, user_tags, user_hidden_tags, user_privacy, user_note,
                        user_summary, tag_categories, updated_at
                    ) VALUES (
                        ?, 'debug-phase3-invoice.txt', 'debug://phase3', 'text/plain', 24,
                        '["invoice","computer"]', 'MEDIUM', 'AI summary should be restorable',
                        0, 'debug', ?, 'debug-phase3-hash', '',
                        'quick_index', 'debug', ?, '', '',
                        'present', ?, '["显卡发票"]', '[]', 'HIGH', 'manual note',
                        '人工摘要：去年买显卡的电子发票',
                        '{"scene":["办公室"],"time":["去年"],"document":["发票"],"privacy":["财务"],"source":["下载"],"free":["显卡发票"]}',
                        ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(
                        mediaId,
                        System.currentTimeMillis(),
                        System.currentTimeMillis(),
                        System.currentTimeMillis(),
                        System.currentTimeMillis(),
                    ),
                )
                refreshSearchIndexes(writable, mediaId)
            }
            val before = debugManualSnapshot(mediaId)
            require(before.contains("人工摘要")) { "manual_summary_missing:$before" }
            val rebuilt = rebuildFts().total
            val hit = search("去年 显卡 发票").firstOrNull { it.id == mediaId }
            require(hit != null) { "search_miss_after_rebuild:total=$rebuilt" }
            require(hit.effectiveSummary.contains("显卡")) { "effective_summary_wrong:${hit.effectiveSummary}" }
            restoreAiSuggestion(mediaId)
            val restored = debugManualSnapshot(mediaId)
            require(restored.contains("AI summary").not()) { "restore_snapshot_unexpected:$restored" }
            "phase3_index_ok:manual_summary,categorized_tags,rebuild_search,local_recall"
        } finally {
            cleanupDebugAssets(mediaId)
        }
    }

    fun debugRunEmbeddingDeploymentSelfTest(): String {
        val inspect = runCatching {
            JSONObject(KernelVaultNativeBridge.inspectEmbeddingModel(embeddingModelConfigFile.absolutePath))
        }.getOrElse { throwable ->
            JSONObject()
                .put("status", "error")
                .put("detail", throwable.message ?: throwable::class.java.simpleName)
        }
        val sample = "发票 显卡 订单 隐私 文档"
        val embed = runCatching {
            JSONObject(KernelVaultNativeBridge.embedText(embeddingModelConfigFile.absolutePath, sample))
        }.getOrElse { throwable ->
            JSONObject()
                .put("status", "error")
                .put("detail", throwable.message ?: throwable::class.java.simpleName)
                .put("vector", JSONArray())
        }
        val rebuilt = runWithBusyRetry("embedding_rebuild") { rebuildFts().total }
        val modelCounts = runWithBusyRetry("embedding_model_counts") {
            readDb { readable ->
            readable.rawQuery(
                """
                SELECT model, COUNT(*)
                FROM asset_vectors
                GROUP BY model
                ORDER BY COUNT(*) DESC, model ASC
                """.trimIndent(),
                emptyArray(),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add("${cursor.getStringOrBlank(0)}=${cursor.getInt(1)}")
                    }
                    }
                }
            }
        }
        val vectorLength = embed.optJSONArray("vector")?.length() ?: 0
        val hnswSize = runCatching { hnswIndexFor(localEmbeddingProvider)?.size ?: 0 }.getOrDefault(0)
        val hnswHits = runCatching {
            readDb { readable -> readable.searchByEmbeddingProvider(sample, localEmbeddingProvider).size }
        }.getOrDefault(-1)
        return buildString {
            append("embedding_status=")
            append(inspect.optString("status", "unknown"))
            append(";detail=")
            append(inspect.optString("detail", ""))
            append(";dim=")
            append(inspect.optInt("vectorDimensions", 0))
            append(";embed_status=")
            append(embed.optString("status", "unknown"))
            append(";embed_vector=")
            append(vectorLength)
            append(";rebuilt=")
            append(rebuilt)
            append(";hnsw_nodes=")
            append(hnswSize)
            append(";hnsw_hits=")
            append(hnswHits)
            append(";models=")
            append(if (modelCounts.isEmpty()) "none" else modelCounts.joinToString(","))
        }
    }

    fun runDebugSelfTest(mode: String): String {
        return when (mode) {
            "backup_compat" -> debugRunBackupCompatibilitySelfTest()
            "work_batch" -> debugRunBackgroundBatchSelfTest()
            "phase3_index" -> debugRunPhase3IndexSelfTest()
            "embedding_ready" -> debugRunEmbeddingDeploymentSelfTest()
            "cleanup" -> debugCleanupSelfTestState()
            else -> "unknown_mode:$mode"
        }
    }

    private fun <T> runWithBusyRetry(label: String, block: () -> T): T {
        var lastError: Throwable? = null
        repeat(6) { attempt ->
            try {
                return block()
            } catch (throwable: Throwable) {
                if (!throwable.isSqliteBusy() || attempt == 5) {
                    throw throwable
                }
                lastError = throwable
                Log.w(
                    "KernelVaultRepository",
                    "retrying busy db op $label attempt=${attempt + 1}: ${throwable.message}",
                )
                Thread.sleep((attempt + 1) * 500L)
            }
        }
        throw lastError ?: IllegalStateException("busy_retry_failed:$label")
    }

    private fun Throwable.isSqliteBusy(): Boolean {
        return this is SQLiteException && (message?.contains("SQLITE_BUSY", ignoreCase = true) == true ||
            message?.contains("database is locked", ignoreCase = true) == true)
    }

    private fun isForegroundScannerActive(status: String): Boolean {
        return status == "queued" || status == "scanning" || status == "ai_analysis" || status == "pausing"
    }

    private fun normalizeMaintenanceState(state: BackgroundMaintenanceState): BackgroundMaintenanceState {
        if (state.status != "waiting_foreground") return state
        if (prefs.getBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false)) return state
        val scanState = scannerState()
        if (isForegroundScannerActive(scanState.status)) return state
        val settings = maintenanceSettings()
        val normalized = when {
            settings.stopped -> state.copy(
                status = "stopped",
                stageTitle = "后台维护已停止",
                detail = "已停止自动一致性检查和后台 AI 分析；现在只会在你手动整理时更新索引。",
                processed = 0,
                total = 0,
                currentItem = "",
                updatedAt = System.currentTimeMillis(),
            )
            settings.paused -> state.copy(
                status = "paused",
                stageTitle = "后台维护已暂停",
                detail = "自动维护已暂停；不会继续跑一致性检查或分批 AI 深度分析。",
                processed = 0,
                total = 0,
                currentItem = "",
                updatedAt = System.currentTimeMillis(),
            )
            else -> state.copy(
                status = "idle",
                stageTitle = "后台维护未运行",
                detail = "当前前台整理没有继续进行；后台 AI 深度分析会在下次整理完成后再继续排队。",
                processed = 0,
                total = 0,
                currentItem = "",
                updatedAt = System.currentTimeMillis(),
            )
        }
        updateMaintenanceState(
            status = normalized.status,
            stageTitle = normalized.stageTitle,
            detail = normalized.detail,
            processed = normalized.processed,
            total = normalized.total,
            currentItem = normalized.currentItem,
        )
        return normalized
    }

    private fun normalizeScannerState(state: ScannerState): ScannerState {
        val now = System.currentTimeMillis()
        val stalePausing = state.status == "pausing" &&
            prefs.getBoolean(KEY_SCAN_PAUSED, false) &&
            now - state.updatedAt >= STALE_PAUSING_TIMEOUT_MS
        val staleActive = isForegroundScannerActive(state.status) &&
            now - state.updatedAt >= STALE_ACTIVE_SCAN_TIMEOUT_MS
        return when {
            stalePausing -> {
                prefs.edit()
                    .putBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false)
                    .putBoolean(KEY_SCAN_PAUSED, true)
                    .apply()
                runCatching { WorkManager.getInstance(appContext).cancelUniqueWork(BACKGROUND_WORK_NAME) }
                updateScanState(status = "paused", queued = (state.total - state.processed).coerceAtLeast(0))
                state.copy(
                    status = "paused",
                    queued = (state.total - state.processed).coerceAtLeast(0),
                    updatedAt = now,
                )
            }
            staleActive -> {
                prefs.edit().putBoolean(KEY_FOREGROUND_SCAN_ACTIVE, false).apply()
                runCatching { WorkManager.getInstance(appContext).cancelUniqueWork(BACKGROUND_WORK_NAME) }
                val nextStatus = if (prefs.getBoolean(KEY_SCAN_PAUSED, false)) "paused" else "idle"
                val nextQueued = if (nextStatus == "paused") (state.total - state.processed).coerceAtLeast(0) else 0
                val nextProcessed = if (nextStatus == "paused") state.processed else 0
                val nextTotal = if (nextStatus == "paused") state.total else 0
                val nextItem = if (nextStatus == "paused") state.currentItem else ""
                updateScanState(
                    status = nextStatus,
                    queued = nextQueued,
                    processed = nextProcessed,
                    total = nextTotal,
                    currentItem = nextItem,
                )
                state.copy(
                    status = nextStatus,
                    queued = nextQueued,
                    processed = nextProcessed,
                    total = nextTotal,
                    currentItem = nextItem,
                    updatedAt = now,
                )
            }
            else -> state
        }
    }

    fun debugCleanupSelfTestState(): String {
        cleanupDebugAssets(-910_001L, -910_002L, -910_003L, -920_001L, -930_001L)
        saveMaintenanceSettings(
            BackgroundMaintenanceSettings(
                enabled = false,
                chargingOnly = true,
                wifiOnly = false,
                idleOnly = true,
                batteryNotLow = true,
                storageNotLow = true,
                paused = false,
                stopped = true,
            ),
        )
        WorkManager.getInstance(appContext).cancelUniqueWork(BACKGROUND_WORK_NAME)
        updateScanState(status = "completed", queued = 0, currentItem = "")
        return "cleanup_ok"
    }

    private fun debugBackupPayload(mediaId: Long, name: String, privacy: String, includeOnlyLegacyColumns: Boolean): JSONObject {
        val asset = JSONObject()
            .put("media_id", mediaId)
            .put("display_name", name)
            .put("uri", "debug://$name")
            .put("mime_type", "text/plain")
            .put("size_bytes", 12)
            .put("tags", JSONArray(listOf("debug", "backup")).toString())
            .put("privacy", privacy)
            .put("summary", "debug backup compatibility row")
            .put("reviewed", 0)
            .put("source", "debug")
            .put("indexed_at", System.currentTimeMillis())
            .put("updated_at", System.currentTimeMillis())
        if (!includeOnlyLegacyColumns) {
            asset
                .put("asset_hash", "debug-$mediaId")
                .put("local_path", "")
                .put("analysis_source", "debug")
                .put("analysis_runtime", "debug")
                .put("analyzed_at", System.currentTimeMillis())
                .put("source_id", "")
                .put("document_id", "")
                .put("exists_state", "present")
                .put("last_seen_at", System.currentTimeMillis())
                .put("user_tags", "[]")
                .put("user_hidden_tags", "[]")
                .put("user_privacy", "")
                .put("user_note", "")
        }
        return JSONObject()
            .put("schema", "kernelvault.index.backup")
            .put("version", 1)
            .put("exported_at", System.currentTimeMillis())
            .put("assets", JSONArray().put(asset))
            .put("scan_sources", JSONArray())
            .put("source_directories", JSONArray())
    }

    private fun encryptDebugBackupPayload(payload: JSONObject, secret: String, version: Int, keyMode: String): JSONObject {
        val salt = ByteArray(BACKUP_SALT_BYTES)
        val iv = ByteArray(BACKUP_GCM_IV_BYTES)
        secureRandom.nextBytes(salt)
        secureRandom.nextBytes(iv)
        val key = deriveBackupKey(secret, salt)
        val cipher = Cipher.getInstance(BACKUP_CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(BACKUP_GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("magic", BACKUP_MAGIC)
            .put("version", version)
            .put("encrypted", true)
            .put("key_mode", keyMode)
            .put("cipher", BACKUP_CIPHER)
            .put("kdf", BACKUP_KDF)
            .put("iterations", BACKUP_KDF_ITERATIONS)
            .put("salt", salt.b64())
            .put("iv", iv.b64())
            .put("ciphertext", ciphertext.b64())
            .put("created_at", System.currentTimeMillis())
    }

    private fun cleanupDebugAssets(vararg mediaIds: Long) {
        if (mediaIds.isEmpty()) return
        writeDb { writable ->
            mediaIds.forEach { mediaId ->
                if (db.hasFts) writable.execSQL("DELETE FROM assets_fts WHERE rowid = ?", arrayOf(mediaId))
                writable.execSQL("DELETE FROM asset_terms WHERE asset_id = ?", arrayOf(mediaId))
                writable.execSQL("DELETE FROM asset_vectors WHERE asset_id = ?", arrayOf(mediaId))
                writable.execSQL("DELETE FROM assets WHERE media_id = ?", arrayOf(mediaId))
            }
        }
    }

    private fun debugAssetExists(mediaId: Long): Boolean {
        return readDb { readable ->
            readable.rawQuery("SELECT 1 FROM assets WHERE media_id = ?", arrayOf(mediaId.toString())).use { cursor ->
                cursor.moveToFirst()
            }
        }
    }

    private fun debugManualSnapshot(mediaId: Long): String {
        return readDb { readable ->
            readable.rawQuery("SELECT user_tags, user_privacy, user_note, user_summary, tag_categories FROM assets WHERE media_id = ?", arrayOf(mediaId.toString())).use { cursor ->
                if (!cursor.moveToFirst()) return@use "missing"
                "${cursor.getStringOrBlank(0)}|${cursor.getStringOrBlank(1)}|${cursor.getStringOrBlank(2)}|${cursor.getStringOrBlank(3)}|${cursor.getStringOrBlank(4)}"
            }
        }
    }

    private fun ByteArray.b64(): String = Base64.getEncoder().encodeToString(this)

    private fun String.fromB64(): ByteArray = Base64.getDecoder().decode(this)

    private fun JSONArray?.orEmptyArray(): JSONArray = this ?: JSONArray()

    private fun String.isCommonAssetName(): Boolean {
        val name = lowercase(Locale.US)
        return COMMON_ASSET_EXTENSIONS.any { name.endsWith(it) }
    }

    private fun String.isIgnoredCommonAssetPath(): Boolean {
        val path = replace('\\', '/').lowercase(Locale.US)
        return COMMON_ASSET_IGNORED_PATHS.any { ignored -> path.contains(ignored) }
    }

    private fun mimeFromName(name: String): String {
        val lower = name.lowercase(Locale.US)
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".doc") -> "application/msword"
            lower.endsWith(".docx") -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            lower.endsWith(".xls") -> "application/vnd.ms-excel"
            lower.endsWith(".xlsx") -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            lower.endsWith(".ppt") -> "application/vnd.ms-powerpoint"
            lower.endsWith(".pptx") -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            lower.endsWith(".txt") -> "text/plain"
            lower.endsWith(".md") -> "text/markdown"
            lower.endsWith(".csv") -> "text/csv"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".xml") -> "application/xml"
            lower.endsWith(".zip") -> "application/zip"
            lower.endsWith(".rar") -> "application/vnd.rar"
            lower.endsWith(".7z") -> "application/x-7z-compressed"
            else -> "application/octet-stream"
        }
    }

    private fun stableNegativeId(uri: Uri): Long {
        return -kotlin.math.abs(uri.toString().hashCode().toLong()).coerceAtLeast(1L)
    }

    private fun VaultAsset.fingerprint(): String {
        return sha256Text("${uri}|${sizeBytes}|${displayName}|${mimeType}|${lastSeenAt}")
    }

    private fun countAssetsBySource(source: String): Int {
        return readDb { readable ->
            readable.rawQuery("SELECT COUNT(*) FROM assets WHERE source = ? AND exists_state = 'present'", arrayOf(source)).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }
    }

    private fun SQLiteDatabase.count(sql: String): Int {
        return rawQuery(sql, emptyArray()).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun android.database.Cursor.toVaultAsset(): VaultAsset {
        val internalTags = JSONArray(getStringOrBlank(5).ifBlank { "[]" }).toStringList()
        val aiTags = JSONArray(getStringOrBlank(6).ifBlank { "[]" }).toStringList()
            .cleanVisibleTags()
            .ifEmpty {
                migrateLegacyVisibleAiTags(
                    displayName = getStringOrBlank(1),
                    mimeType = getStringOrBlank(3),
                    legacyTags = internalTags,
                    summary = getStringOrBlank(8),
                )
            }
        val userTags = JSONArray(getStringOrBlank(18).ifBlank { "[]" }).toStringList().cleanVisibleTags()
        val userPrivacy = getStringOrBlank(19)
        val privacy = normalizePrivacy(userPrivacy.ifBlank { getString(7) })
        val displayName = getString(1)
        val mimeType = getString(3)
        val rawSummary = getString(8)
        val safeSummary = sanitizeStoredSummary(
            displayName = displayName,
            mimeType = mimeType,
            rawSummary = rawSummary,
            aiTags = aiTags,
        )
        return VaultAsset(
            id = getLong(0),
            displayName = displayName,
            uri = getString(2),
            mimeType = mimeType,
            sizeBytes = getLong(4),
            tags = internalTags,
            privacy = privacy,
            summary = safeSummary,
            reviewed = getInt(9) == 1,
            source = getString(10),
            indexedAt = getLong(11),
            assetHash = getString(12),
            localPath = getString(13),
            analysisSource = getString(14),
            analysisRuntime = getString(15),
            analyzedAt = getLong(16),
            matchReason = getString(17),
            aiTags = aiTags,
            userTags = userTags,
            userPrivacy = userPrivacy,
            userNote = getStringOrBlank(20),
            existsState = getStringOrBlank(21).ifBlank { "present" },
            lastSeenAt = getLongOrZero(22),
            sourceId = getStringOrBlank(23),
            documentId = getStringOrBlank(24),
            userSummary = getStringOrBlank(25),
            tagCategories = runCatching {
                JSONObject(getStringOrBlank(26).ifBlank { "{}" }).toStringListMap()
            }.getOrDefault(emptyMap()),
        )
    }

    private fun sanitizeStoredSummary(
        displayName: String,
        mimeType: String,
        rawSummary: String,
        aiTags: List<String>,
    ): String {
        if (rawSummary.isMeaningfulUserFacingSummary()) return rawSummary.toChineseSummary().take(240)
        val tags = aiTags.cleanVisibleTags()
        return naturalSummaryFromTags(tags).takeIf { tags.isNotEmpty() && it != "已完成本地整理。" } ?: when {
            mimeType.lowercase(Locale.US).startsWith("image/") -> "这张图片已完成本地整理，后续可继续用本机 AI 精修补充内容摘要。"
            mimeType.lowercase(Locale.US).startsWith("audio/") -> "这段音频已完成本地整理，后续可继续补充内容摘要。"
            mimeType.lowercase(Locale.US).startsWith("video/") -> "这段视频已完成本地整理，后续可继续补充内容摘要。"
            mimeType.lowercase(Locale.US).contains("pdf") || mimeType.lowercase(Locale.US).startsWith("text/") || mimeType.lowercase(Locale.US).startsWith("application/") ->
                "这份文档已完成本地整理，后续可继续补充更细的内容摘要。"
            displayName.isNotBlank() -> "已完成本地整理：$displayName。"
            else -> "已完成本地整理。"
        }
    }

    private fun naturalSummaryFromTags(tags: List<String>): String {
        val cleanTags = tags.cleanVisibleTags()
        return when {
            "电子发票" in cleanTags -> "这份资料更像票据或发票，建议作为财务凭证留存。"
            "合同" in cleanTags -> "这份资料更像合同或协议，建议按重要文档复核保存。"
            "证件" in cleanTags -> "这份资料可能涉及证件信息，建议注意隐私保护。"
            "证书资料" in cleanTags -> "这份资料更像证书、证明或资质文件，适合作为重要资料留存。"
            "游戏截图" in cleanTags -> "这是一张游戏界面截图，画面包含对战记录、胜负结果、角色阵容或等级等信息，适合作为游戏战报留存。"
            "聊天截图" in cleanTags || "聊天记录" in cleanTags -> "这份资料更像聊天或对话记录，建议按隐私内容复核。"
            "风景照片" in cleanTags -> "这张图片更像风景或旅行记录。"
            "家庭合影" in cleanTags -> "这张图片更像家庭或人物合影。"
            cleanTags.isNotEmpty() -> "已完成本机识别，关键词包括：${cleanTags.take(3).joinToString("、")}。"
            else -> "已完成本地整理。"
        }
    }

    private fun android.database.Cursor.getStringOrBlank(index: Int): String {
        return if (index >= 0 && index < columnCount && !isNull(index)) getString(index).orEmpty() else ""
    }

    private fun android.database.Cursor.getLongOrZero(index: Int): Long {
        return if (index >= 0 && index < columnCount && !isNull(index)) getLong(index) else 0L
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) add(optString(index))
        }
    }

    private fun String.toFtsQuery(): String {
        return trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" OR ") { token -> "\"${token.replace("\"", "\"\"")}\"" }
            .ifBlank { "\"$this\"" }
    }

    companion object {
        private const val TAG = "KernelVaultRepo"
        private const val KEY_SCAN_PAUSED = "scan_paused"
        private const val KEY_SCAN_CANCELLED = "scan_cancelled"
        private const val KEY_FOREGROUND_SCAN_ACTIVE = "foreground_scan_active"
        private const val KEY_HEAVY_OP_ACTIVE = "heavy_op_active"
        private const val HEAVY_OP_WAIT_MAX_MS = 12_000L
        private const val HEAVY_OP_WAIT_POLL_MS = 300L
        private const val STALE_PAUSING_TIMEOUT_MS = 2_500L
        private const val STALE_ACTIVE_SCAN_TIMEOUT_MS = 120_000L
        private const val KEY_SCAN_STATUS = "scan_status"
        private const val KEY_SCAN_QUEUED = "scan_queued"
        private const val KEY_SCAN_PROCESSED = "scan_processed"
        private const val KEY_SCAN_TOTAL = "scan_total"
        private const val KEY_SCAN_CURRENT_ITEM = "scan_current_item"
        private const val KEY_SCAN_RETRY_COUNT = "scan_retry_count"
        private const val KEY_SCAN_UPDATED_AT = "scan_updated_at"
        private const val KEY_MAINTENANCE_ENABLED = "maintenance_enabled"
        private const val KEY_MAINTENANCE_CHARGING_ONLY = "maintenance_charging_only"
        private const val KEY_MAINTENANCE_WIFI_ONLY = "maintenance_wifi_only"
        private const val KEY_MAINTENANCE_IDLE_ONLY = "maintenance_idle_only"
        private const val KEY_MAINTENANCE_BATTERY_NOT_LOW = "maintenance_battery_not_low"
        private const val KEY_MAINTENANCE_STORAGE_NOT_LOW = "maintenance_storage_not_low"
        private const val KEY_MAINTENANCE_PAUSED = "maintenance_paused"
        private const val KEY_MAINTENANCE_STOPPED = "maintenance_stopped"
        private const val KEY_MAINTENANCE_STATUS = "maintenance_status"
        private const val KEY_MAINTENANCE_STAGE_TITLE = "maintenance_stage_title"
        private const val KEY_MAINTENANCE_DETAIL = "maintenance_detail"
        private const val KEY_MAINTENANCE_PROCESSED = "maintenance_processed"
        private const val KEY_MAINTENANCE_TOTAL = "maintenance_total"
        private const val KEY_MAINTENANCE_CURRENT_ITEM = "maintenance_current_item"
        private const val KEY_MAINTENANCE_UPDATED_AT = "maintenance_updated_at"
        private const val BACKGROUND_WORK_NAME = "kernelvault-background-maintenance"
        private const val MAX_MODEL_CACHE_BYTES = 30L * 1024L * 1024L
        private const val MEDIA_SCAN_DEEP_ANALYSIS_LIMIT = 96
        private const val FOREGROUND_VISIBLE_AI_SCAN_LIMIT = 120
        private const val FOREGROUND_VISIBLE_AI_BUDGET = 6
        private const val FOREGROUND_VISIBLE_AI_MIN_PRIORITY = 4
        private const val MAX_DOCUMENT_TEXT_BYTES = 512 * 1024
        private const val SCAN_PROGRESS_UPDATE_STEP = 1
        private const val SAF_TREE_SCAN_LIMIT = 600
        private const val SAF_TREE_MAX_DEPTH = 12
        private const val COMMON_ASSET_SCAN_LIMIT = 600
        private const val BACKGROUND_INDEX_SCAN_LIMIT = 600
        private const val NATIVE_VISION_ANALYSIS_TIMEOUT_MS = 120_000L
        private const val NATIVE_VISION_TIMEOUT_COOLDOWN_MS = 10 * 60_000L
        private const val BACKGROUND_AI_BATCH_LIMIT = 12
        private const val BACKGROUND_RESCHEDULE_SECONDS = 15L
        private const val BACKGROUND_LOW_POWER_DELAY_SECONDS = 30L
        private const val MAX_COMMON_ASSET_BYTES = 256L * 1024L * 1024L
        private const val BACKUP_MAGIC = "KVAULT1"
        private const val BACKUP_VERSION = 2
        private const val BACKUP_KEY_MODE_USER_SECRET = "user_secret"
        private const val BACKUP_KEY_MODE_DEVICE_LEGACY = "device_bound_legacy"
        private const val BACKUP_CIPHER = "AES/GCM/NoPadding"
        private const val BACKUP_KDF = "PBKDF2WithHmacSHA256"
        private const val BACKUP_KDF_ITERATIONS = 120_000
        private const val BACKUP_KEY_BITS = 256
        private const val BACKUP_SALT_BYTES = 16
        private const val BACKUP_GCM_IV_BYTES = 12
        private const val BACKUP_GCM_TAG_BITS = 128
        private const val MIN_BACKUP_SECRET_LENGTH = 8
        private const val LOCAL_EMBEDDING_MODEL_HASH_V1 = "local_hash_embedding_v1"
        private const val LOCAL_EMBEDDING_DIM_HASH_V1 = 64
        private const val LOCAL_EMBEDDING_MODEL_NATIVE_V1 = "mnn_embedding_v1"
        private const val LOCAL_EMBEDDING_DIM_NATIVE_FALLBACK = 768
        private const val MAX_VISIBLE_AI_TAGS = 6
        private const val TAG_SCHEMA_MIGRATION_BATCH_SIZE = 48
        private val secureRandom = SecureRandom()
        private val TAG_CATEGORY_KEYS = listOf("scene", "time", "document", "privacy", "source", "free")
        private val QUICK_ANALYSIS_SOURCES = listOf("", "quick_index", "kotlin_fallback", "native_fallback", "mnn_schema_invalid")
        private val HIDDEN_VISIBLE_TAGS = setOf(
            "quick_index",
            "image",
            "video",
            "audio",
            "document",
            "archive",
            "local_asset",
            "mnn_schema_invalid",
            "mnn_repaired",
            "native_fallback",
            "kotlin_fallback",
            "快速整理",
            "本地文件",
        )
        private val TYPE_ONLY_VISIBLE_TAGS = setOf("图片", "照片", "视频", "音频", "文档", "压缩包", "本地文件")
        private val USER_INVISIBLE_TAGS = HIDDEN_VISIBLE_TAGS + TYPE_ONLY_VISIBLE_TAGS
        private val COMMON_ASSET_MIME_TYPES = listOf(
            "application/pdf",
            "application/msword",
            "application/vnd.ms-excel",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "text/plain",
            "text/markdown",
            "text/csv",
            "application/json",
            "application/xml",
            "application/zip",
            "application/vnd.rar",
            "application/x-7z-compressed",
        )
        private val COMMON_ASSET_EXTENSIONS = listOf(
            ".jpg", ".jpeg", ".png", ".webp", ".heic", ".gif",
            ".mp4", ".mov", ".mkv", ".3gp",
            ".mp3", ".m4a", ".wav", ".aac", ".ogg", ".amr",
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
            ".txt", ".md", ".csv", ".json", ".xml", ".log",
            ".zip", ".rar", ".7z", ".kvault",
        )
        private val COMMON_ASSET_IGNORED_PATHS = listOf(
            "android/data",
            "android/obb",
            "/cache/",
            "/caches/",
            "/.thumbnails/",
            "node_modules",
            ".gradle",
            "/tmp/",
            "/temp/",
        )
    }

    private data class AnalysisCandidate(
        val asset: VaultAsset,
        val cached: CachedAsset,
        val preserved: PreservedAnalysis?,
        val shouldRunVision: Boolean,
    )

    private fun updateScanState(
        status: String? = null,
        queued: Int? = null,
        processed: Int? = null,
        total: Int? = null,
        currentItem: String? = null,
        retryCount: Int? = null,
    ) {
        prefs.edit().apply {
            if (status != null) putString(KEY_SCAN_STATUS, status)
            if (queued != null) putInt(KEY_SCAN_QUEUED, queued)
            if (processed != null) putInt(KEY_SCAN_PROCESSED, processed)
            if (total != null) putInt(KEY_SCAN_TOTAL, total)
            if (currentItem != null) putString(KEY_SCAN_CURRENT_ITEM, currentItem)
            if (retryCount != null) putInt(KEY_SCAN_RETRY_COUNT, retryCount)
            putLong(KEY_SCAN_UPDATED_AT, System.currentTimeMillis())
        }.apply()
    }

    fun updateMaintenanceState(
        status: String? = null,
        stageTitle: String? = null,
        detail: String? = null,
        processed: Int? = null,
        total: Int? = null,
        currentItem: String? = null,
    ) {
        prefs.edit().apply {
            if (status != null) putString(KEY_MAINTENANCE_STATUS, status)
            if (stageTitle != null) putString(KEY_MAINTENANCE_STAGE_TITLE, stageTitle)
            if (detail != null) putString(KEY_MAINTENANCE_DETAIL, detail)
            if (processed != null) putInt(KEY_MAINTENANCE_PROCESSED, processed)
            if (total != null) putInt(KEY_MAINTENANCE_TOTAL, total)
            if (currentItem != null) putString(KEY_MAINTENANCE_CURRENT_ITEM, currentItem)
            putLong(KEY_MAINTENANCE_UPDATED_AT, System.currentTimeMillis())
        }.apply()
    }

    private fun acquireForegroundWriteGuard(action: String, block: () -> Unit) {
        synchronized(foregroundWriteLock) {
            runWithBusyRetry(action, block)
        }
    }
}

class KernelVaultScanWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        setForeground(
            KernelVaultNotifications.maintenanceForegroundInfo(
                applicationContext,
                title = "KernelVault 后台维护",
                detail = "准备检查新增资源与 AI 队列。",
            ),
        )
        return try {
            KernelVaultRepository(applicationContext).runBackgroundMaintenanceBatch { title, detail, progressCurrent, progressTotal ->
                KernelVaultNotifications.showMaintenanceStatus(
                    applicationContext,
                    title = title,
                    detail = detail,
                    progressCurrent = progressCurrent,
                    progressTotal = progressTotal,
                )
            }
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            KernelVaultRepository(applicationContext).apply {
                updateMaintenanceState(
                    status = "queued",
                    stageTitle = "后台维护稍后继续",
                    detail = "当前批次被系统或前台整理中断；剩余 AI 分析会自动重新排队。",
                    processed = 0,
                    total = 0,
                    currentItem = "",
                )
            }
            Log.i("KernelVaultWorker", "Background scan cancelled; will retry.", cancelled)
            Result.retry()
        } catch (it: Throwable) {
            KernelVaultRepository(applicationContext).apply {
                updateMaintenanceState(
                    status = "failed",
                    stageTitle = "后台维护执行失败",
                    detail = it.message ?: "WorkManager 本轮执行失败，系统会稍后重试。",
                    processed = 0,
                    total = 0,
                    currentItem = "",
                )
            }
            Log.e("KernelVaultWorker", "Background scan failed", it)
            Result.retry()
        }
    }
}
