package com.khazix.kernelvault

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.work.WorkManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DebugSelfTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val mode = intent.getStringExtra(EXTRA_MODE).orEmpty()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_LAST_MODE, mode)
            .putString(KEY_LAST_RESULT, "queued")
            .putLong(KEY_LAST_AT, System.currentTimeMillis())
            .apply()

        var statusText by mutableStateOf("正在执行自检：$mode")
        setContent {
            KernelVaultTheme {
                Surface(color = Color(0xFFF6F0E6)) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(text = "KernelVault Debug Self Test", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
            }
        }

        lifecycleScope.launch {
            WorkManager.getInstance(applicationContext).cancelUniqueWork(BACKGROUND_WORK_NAME)
            delay(800)
            prefs.edit()
                .putString(KEY_LAST_MODE, mode)
                .putString(KEY_LAST_RESULT, "running")
                .putLong(KEY_LAST_AT, System.currentTimeMillis())
                .apply()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    KernelVaultRepository(applicationContext).runDebugSelfTest(mode)
                }.getOrElse { throwable ->
                    "failed:${throwable.message ?: throwable::class.java.simpleName}"
                }
            }
            prefs.edit()
                .putString(KEY_LAST_MODE, mode)
                .putString(KEY_LAST_RESULT, result)
                .putLong(KEY_LAST_AT, System.currentTimeMillis())
                .apply()
            statusText = result
            Log.i(TAG, "mode=$mode result=$result")
            finish()
        }
    }

    private companion object {
        private const val TAG = "KernelVaultSelfTest"
        private const val PREFS_NAME = "kernelvault_debug_self_test"
        private const val KEY_LAST_MODE = "last_mode"
        private const val KEY_LAST_RESULT = "last_result"
        private const val KEY_LAST_AT = "last_at"
        private const val EXTRA_MODE = "mode"
        private const val BACKGROUND_WORK_NAME = "kernelvault-background-maintenance"
    }
}
