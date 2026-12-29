package com.lastwave.app.data.travel

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TravelExpiryEntryPoint {
    fun reconciler(): TravelExpiryReconciler
}

@Singleton
class TravelExpiryScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun scheduleNextExpiry(nextExpiryMs: Long?, nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (nextExpiryMs == null) {
                wm.cancelUniqueWork(WORK_NEXT_EXPIRY)
                return@runCatching
            }
            val delayMs = (nextExpiryMs - nowMs).coerceAtLeast(0L)
            val request = OneTimeWorkRequestBuilder<TravelExpiryWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()
            wm.enqueueUniqueWork(WORK_NEXT_EXPIRY, ExistingWorkPolicy.REPLACE, request)
        }
    }

    fun scheduleImmediateReconcile() {
        runCatching {
            val request = OneTimeWorkRequestBuilder<TravelExpiryWorker>().build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(WORK_IMMEDIATE, ExistingWorkPolicy.REPLACE, request)
        }
    }

    fun ensureSafetyNetPeriodic() {
        runCatching {
            val request = PeriodicWorkRequestBuilder<TravelExpiryWorker>(6L, TimeUnit.HOURS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }

    companion object {
        const val WORK_NEXT_EXPIRY = "travel_mode_next_expiry"
        const val WORK_IMMEDIATE = "travel_mode_immediate_reconcile"
        const val WORK_PERIODIC = "travel_mode_periodic_reconcile"
    }
}

class TravelExpiryWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            val reconciler = EntryPointAccessors.fromApplication(
                applicationContext,
                TravelExpiryEntryPoint::class.java,
            ).reconciler()
            reconciler.reconcileNow(scheduleNext = true)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
