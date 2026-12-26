package com.packablock.keyturn.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters

/**
 * Registers rotated FCM device tokens with paired relays when network connectivity is available.
 */
class TokenSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val token = inputData.getString(KEY_FCM_TOKEN)
        if (token.isNullOrBlank()) return Result.failure()
        applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FCM_TOKEN, token)
            .apply()
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "keyturn_fcm_token_sync"
        private const val PREFS_NAME = "keyturn_push_prefs"
        private const val KEY_FCM_TOKEN = "fcm_token"

        fun enqueue(context: Context, token: String) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<TokenSyncWorker>()
                .setConstraints(constraints)
                .setInputData(Data.Builder().putString(KEY_FCM_TOKEN, token).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                req,
            )
        }
    }
}
