package com.khazix.kernelvault

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf

class DebugSelfTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val mode = intent.getStringExtra("mode").orEmpty()
        context.getSharedPreferences("kernelvault_debug_self_test", Context.MODE_PRIVATE)
            .edit()
            .putString("last_mode", mode)
            .putString("last_result", "queued")
            .putLong("last_at", System.currentTimeMillis())
            .apply()
        val request = OneTimeWorkRequestBuilder<DebugSelfTestWorker>()
            .setInputData(workDataOf("mode" to mode))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(
                "kernelvault-debug-self-test",
                ExistingWorkPolicy.REPLACE,
                request,
            )
        Log.i(TAG, "mode=$mode enqueued=${request.id}")
    }

    private companion object {
        private const val ACTION = "com.khazix.kernelvault.DEBUG_SELF_TEST"
        private const val TAG = "KernelVaultSelfTest"
    }
}
