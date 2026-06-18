package com.khazix.kernelvault

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.util.Log
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class RemoteAiNativeClient(private val context: Context) {
    private val serviceIntent = Intent(context, LocalAiNativeService::class.java)
    @Volatile
    private var binder: IBinder? = null
    @Volatile
    private var servicePid: Int = 0
    @Volatile
    private var bound = false
    @Volatile
    private var watchdog: ScheduledFuture<*>? = null
    private val lock = Any()
    private var connection: ServiceConnection? = null
    private val watchdogExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "KernelVaultRemoteAiWatchdog").apply { isDaemon = true }
    }

    fun analyzeAsset(
        displayName: String,
        mimeType: String,
        sizeBytes: Long,
        assetUri: String,
        localAssetPath: String,
        modelConfigPath: String,
    ): String {
        val service = ensureBound()
        startWatchdog("analyze_asset_timeout")
        return try {
            transactString(service, LocalAiNativeService.TRANSACTION_ANALYZE_ASSET) {
                writeString(displayName)
                writeString(mimeType)
                writeLong(sizeBytes)
                writeString(assetUri)
                writeString(localAssetPath)
                writeString(modelConfigPath)
            }
        } finally {
            cancelWatchdog()
        }
    }

    fun shutdown(reason: String) {
        val pid = servicePid
        Log.w(TAG, "Shutting down remote AI process reason=$reason pid=$pid bound=$bound")
        runCatching { context.unbindService(requireNotNull(connection)) }
        bound = false
        binder = null
        connection = null
        servicePid = 0
        runCatching { context.stopService(serviceIntent) }
        if (pid > 0) {
            runCatching { Process.killProcess(pid) }
        }
    }

    private fun startWatchdog(reason: String) {
        cancelWatchdog()
        val pidAtStart = servicePid
        watchdog = watchdogExecutor.schedule({
            Log.e(TAG, "Remote AI watchdog fired reason=$reason pid=$pidAtStart")
            shutdown(reason)
        }, REMOTE_ANALYZE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelWatchdog() {
        watchdog?.cancel(false)
        watchdog = null
    }

    private fun ensureBound(): IBinder {
        binder?.let { if (it.isBinderAlive) return it }
        synchronized(lock) {
            binder?.let { if (it.isBinderAlive) return it }
            val latch = CountDownLatch(1)
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    Log.i(TAG, "Remote AI service connected: $name")
                    val connectedBinder = service
                    if (connectedBinder == null) {
                        binder = null
                        bound = false
                        latch.countDown()
                        return
                    }
                    binder = connectedBinder
                    bound = true
                    connectedBinder.linkToDeath({
                        Log.w(TAG, "Remote AI service binder died")
                        binder = null
                        servicePid = 0
                        bound = false
                    }, 0)
                    runCatching {
                        servicePid = transactInt(connectedBinder, LocalAiNativeService.TRANSACTION_GET_PID)
                        Log.i(TAG, "Remote AI service pid=$servicePid")
                    }
                    latch.countDown()
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    Log.w(TAG, "Remote AI service disconnected: $name")
                    binder = null
                    servicePid = 0
                    bound = false
                }
            }
            connection = conn
            val started = context.bindService(serviceIntent, conn, Context.BIND_AUTO_CREATE)
            if (!started) {
                throw IOException("bindService returned false for ${LocalAiNativeService::class.java.simpleName}")
            }
            if (!latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                runCatching { context.unbindService(conn) }
                throw TimeoutException("Timed out waiting for ${LocalAiNativeService::class.java.simpleName} bind")
            }
            return requireNotNull(binder) { "Remote AI binder missing after bind" }
        }
    }

    private fun transactInt(service: IBinder, code: Int): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(LocalAiNativeService.DESCRIPTOR)
            if (!service.transact(code, data, reply, 0)) {
                throw IOException("Binder transact failed for code=$code")
            }
            reply.readException()
            reply.readInt()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun transactString(service: IBinder, code: Int, write: Parcel.() -> Unit): String {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(LocalAiNativeService.DESCRIPTOR)
            data.write()
            if (!service.transact(code, data, reply, 0)) {
                throw IOException("Binder transact failed for code=$code")
            }
            reply.readException()
            reply.readString().orEmpty()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "KernelVaultRemoteAI"
        private const val BIND_TIMEOUT_MS = 5_000L
        private const val REMOTE_ANALYZE_TIMEOUT_MS = 45_000L
    }
}
