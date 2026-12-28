package com.lastwave.app.data.travel

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.lastwave.app.R
import dagger.hilt.android.EntryPointAccessors

/**
 * WorkManager fallback for authorized Travel Mode downloads on API 24-33
 * (or when a UIDT job cannot be scheduled on API 34+).
 */
class TravelTransferWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val tripId = inputData.getString(TravelTransferScheduler.EXTRA_TRIP_ID)
            ?.takeIf(String::isNotBlank)
            ?: return Result.failure()

        val notificationId = TravelTransferNotifications.notificationIdForTrip(tripId)
        val startNote = TravelTransferNotifications.build(
            context = applicationContext,
            title = applicationContext.getString(R.string.travel_mode_title),
            contentText = applicationContext.getString(R.string.travel_transfer_preparing),
        )
        runCatching { setForeground(createForegroundInfo(notificationId, startNote)) }

        return try {
            val runner = EntryPointAccessors.fromApplication(
                applicationContext,
                TravelTransferEntryPoint::class.java,
            ).runner()
            when (
                runner.runTripTransfers(tripId) { p ->
                    val pct = if (p.totalTracks > 0) ((p.completedTracks * 100) / p.totalTracks) else null
                    val note = TravelTransferNotifications.build(
                        context = applicationContext,
                        title = p.tripName,
                        contentText = "${p.completedTracks}/${p.totalTracks} · ${p.currentTrackTitle}",
                        progress = pct,
                    )
                    runCatching {
                        val nm = applicationContext.getSystemService(android.app.NotificationManager::class.java)
                        nm?.notify(notificationId, note)
                    }
                }
            ) {
                TravelTransferResult.WAITING_FOR_WIFI -> Result.retry()
                TravelTransferResult.COMPLETED,
                TravelTransferResult.PAUSED,
                TravelTransferResult.LOW_STORAGE,
                TravelTransferResult.EXPIRED_OR_CANCELLED,
                TravelTransferResult.FAILED,
                -> Result.success()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun createForegroundInfo(notificationId: Int, notification: android.app.Notification): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
}
