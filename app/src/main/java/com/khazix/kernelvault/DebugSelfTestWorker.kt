package com.khazix.kernelvault

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DebugSelfTestWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val mode = inputData.getString(KEY_MODE).orEmpty()
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_LAST_MODE, mode)
            .putString(KEY_LAST_RESULT, "running")
            .putLong(KEY_LAST_AT, System.currentTimeMillis())
            .apply()

        val result = runCatching {
            val repository = KernelVaultRepository(applicationContext)
            repository.runDebugSelfTest(mode)
        }.getOrElse { throwable ->
            "failed:${throwable.message ?: throwable::class.java.simpleName}"
        }

        prefs.edit()
            .putString(KEY_LAST_MODE, mode)
            .putString(KEY_LAST_RESULT, result)
            .putLong(KEY_LAST_AT, System.currentTimeMillis())
            .apply()
        Log.i(TAG, "mode=$mode result=$result")
        Result.success()
    }

    private companion object {
        private const val TAG = "KernelVaultSelfTest"
        private const val PREFS_NAME = "kernelvault_debug_self_test"
        private const val KEY_MODE = "mode"
        private const val KEY_LAST_MODE = "last_mode"
        private const val KEY_LAST_RESULT = "last_result"
        private const val KEY_LAST_AT = "last_at"
    }
}
