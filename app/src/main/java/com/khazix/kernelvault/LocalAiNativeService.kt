package com.khazix.kernelvault

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.util.Log

class LocalAiNativeService : Service() {
    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            return when (code) {
                TRANSACTION_GET_PID -> {
                    data.enforceInterface(DESCRIPTOR)
                    reply?.writeNoException()
                    reply?.writeInt(Process.myPid())
                    true
                }
                TRANSACTION_ANALYZE_ASSET -> {
                    data.enforceInterface(DESCRIPTOR)
                    val displayName = data.readString().orEmpty()
                    val mimeType = data.readString().orEmpty()
                    val sizeBytes = data.readLong()
                    val assetUri = data.readString().orEmpty()
                    val localAssetPath = data.readString().orEmpty()
                    val modelConfigPath = data.readString().orEmpty()
                    Log.i(TAG, "remote analyze begin pid=${Process.myPid()} name=$displayName mime=$mimeType")
                    val result = KernelVaultNativeBridge.analyzeAsset(
                        displayName = displayName,
                        mimeType = mimeType,
                        sizeBytes = sizeBytes,
                        assetUri = assetUri,
                        localAssetPath = localAssetPath,
                        modelConfigPath = modelConfigPath,
                    )
                    Log.i(TAG, "remote analyze end pid=${Process.myPid()} bytes=${result.length}")
                    reply?.writeNoException()
                    reply?.writeString(result)
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    companion object {
        private const val TAG = "KernelVaultAiSvc"
        const val DESCRIPTOR = "com.khazix.kernelvault.LocalAiNativeService"
        const val TRANSACTION_GET_PID = IBinder.FIRST_CALL_TRANSACTION + 1
        const val TRANSACTION_ANALYZE_ASSET = IBinder.FIRST_CALL_TRANSACTION + 2
    }
}
