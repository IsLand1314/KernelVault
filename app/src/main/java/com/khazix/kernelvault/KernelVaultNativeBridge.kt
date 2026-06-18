package com.khazix.kernelvault

object KernelVaultNativeBridge {
    data class LoadState(
        val mnnLoaded: Boolean,
        val nativeLoaded: Boolean,
        val detail: String,
    ) {
        val canUseNative: Boolean = nativeLoaded
    }

    val loadState: LoadState by lazy(::loadLibraries)

    fun bridgeVersion(): String {
        return if (loadState.canUseNative) nativeGetBridgeVersion() else "bridge-unavailable"
    }

    fun runtimeSummary(): String {
        return if (loadState.canUseNative) nativeDescribeRuntime() else loadState.detail
    }

    fun inspectModel(configPath: String, modelRootPath: String): String {
        return if (loadState.canUseNative) {
            nativeInspectModel(configPath, modelRootPath)
        } else {
            """{"status":"native_unavailable","detail":"${loadState.detail}","runtimeSummary":"bridge unavailable","modelRootPath":"$modelRootPath","configPath":"$configPath"}"""
        }
    }

    fun analyzeAsset(displayName: String, mimeType: String, sizeBytes: Long, assetUri: String, localAssetPath: String, modelConfigPath: String): String {
        return if (loadState.canUseNative) {
            nativeAnalyzeAsset(displayName, mimeType, sizeBytes, assetUri, localAssetPath, modelConfigPath)
        } else {
            """{"tags":["local_asset"],"privacy":"LOW","summary":"Native bridge unavailable; indexed with Kotlin fallback."}"""
        }
    }

    fun inspectEmbeddingModel(configPath: String): String {
        return if (loadState.canUseNative) {
            nativeInspectEmbeddingModel(configPath)
        } else {
            """{"status":"native_unavailable","detail":"${loadState.detail}","runtimeSummary":"bridge unavailable","modelId":"mnn_embedding_v1","vectorDimensions":0,"configPath":"$configPath"}"""
        }
    }

    fun embedText(configPath: String, text: String): String {
        return if (loadState.canUseNative) {
            nativeEmbedText(configPath, text)
        } else {
            """{"status":"native_unavailable","detail":"${loadState.detail}","runtimeSummary":"bridge unavailable","modelId":"mnn_embedding_v1","vectorDimensions":0,"vector":[],"configPath":"$configPath"}"""
        }
    }

    private fun loadLibraries(): LoadState {
        val mnnResult = runCatching { System.loadLibrary("MNN") }
        val nativeResult = runCatching { System.loadLibrary("kernelvault_native") }
        val detail = buildString {
            append("mnnLoaded=")
            append(mnnResult.isSuccess)
            append(", nativeLoaded=")
            append(nativeResult.isSuccess)
            append(", message=")
            append(
                nativeResult.exceptionOrNull()?.message
                    ?: mnnResult.exceptionOrNull()?.message
                    ?: "ok",
            )
        }
        return LoadState(
            mnnLoaded = mnnResult.isSuccess,
            nativeLoaded = nativeResult.isSuccess,
            detail = detail,
        )
    }

    private external fun nativeGetBridgeVersion(): String

    private external fun nativeDescribeRuntime(): String

    private external fun nativeInspectModel(configPath: String, modelRootPath: String): String

    private external fun nativeInspectEmbeddingModel(configPath: String): String

    private external fun nativeEmbedText(configPath: String, text: String): String

    private external fun nativeAnalyzeAsset(
        displayName: String,
        mimeType: String,
        sizeBytes: Long,
        assetUri: String,
        localAssetPath: String,
        modelConfigPath: String,
    ): String
}
