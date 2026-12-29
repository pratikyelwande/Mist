package com.lastwave.app.data.travel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.lastwave.app.MainShellActivity
import com.lastwave.app.R
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TravelTransferEntryPoint {
    fun runner(): TravelTransferRunner
}

/**
 * Schedules authorized Travel Mode downloads without exhausting Android 15's
 * shared `dataSync` 6-hour foreground service budget:
 * - API 34+: User-Initiated Data Transfer (UIDT) `JobService`
 * - API 24-33 (or if UIDT cannot be scheduled): WorkManager `CoroutineWorker` fallback
 */
@Singleton
class TravelTransferScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun enqueueTransfer(tripId: String, wifiOnly: Boolean, estimatedBytes: Long = 0L) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val scheduled = runCatching {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return@runCatching false
                val reqBuilder = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                if (wifiOnly) {
                    reqBuilder.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                }
                val extras = PersistableBundle().apply { putString(EXTRA_TRIP_ID, tripId) }
                val jobId = jobIdForTrip(tripId)
                val info = JobInfo.Builder(
                    jobId,
                    ComponentName(context, TravelTransferJobService::class.java),
                )
                    .setUserInitiated(true)
                    .setRequiredNetwork(reqBuilder.build())
                    .setEstimatedNetworkBytes(estimatedBytes.coerceAtLeast(1L), 0L)
                    .setExtras(extras)
                    .build()
                scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
            }.getOrDefault(false)
            if (scheduled) return
        }

        enqueueWorkManagerFallback(tripId, wifiOnly)
    }

    private fun enqueueWorkManagerFallback(tripId: String, wifiOnly: Boolean) {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val input = Data.Builder().putString(EXTRA_TRIP_ID, tripId).build()
            val request = OneTimeWorkRequestBuilder<TravelTransferWorker>()
                .setConstraints(constraints)
                .setInputData(input)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(workNameForTrip(tripId), ExistingWorkPolicy.REPLACE, request)
        }
    }

    fun cancelTransfer(tripId: String) {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(workNameForTrip(tripId))
        }
        runCatching {
            context.getSystemService(JobScheduler::class.java)?.cancel(jobIdForTrip(tripId))
        }
    }

    companion object {
        const val EXTRA_TRIP_ID = "travel_trip_id"
        private const val JOB_ID_BASE = 48_000
        private const val JOB_ID_RANGE = 10_000

        fun jobIdForTrip(tripId: String): Int =
            JOB_ID_BASE + ((tripId.hashCode() and 0x7fffffff) % JOB_ID_RANGE)

        fun workNameForTrip(tripId: String): String = "travel_transfer_$tripId"
    }
}

internal object TravelTransferNotifications {
    const val CHANNEL_ID = "travel_mode_transfers"
    const val NOTIFICATION_ID_BASE = 49_000

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.travel_transfer_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.travel_transfer_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun notificationIdForTrip(tripId: String): Int =
        NOTIFICATION_ID_BASE + ((tripId.hashCode() and 0x7fffffff) % 1_000)

    fun build(
        context: Context,
        title: String,
        contentText: String,
        progress: Int? = null,
        max: Int = 100,
    ): Notification {
        ensureChannel(context)
        val intent = Intent(context, MainShellActivity::class.java)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, 0, intent, pendingFlags)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_logo)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (progress != null) setProgress(max, progress, false)
                else setProgress(0, 0, true)
            }
            .build()
    }
}
