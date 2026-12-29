package com.lastwave.app.data.travel

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import androidx.annotation.RequiresApi
import com.lastwave.app.R
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android 14+ User-Initiated Data Transfer (UIDT) service for authorized Travel Mode downloads.
 * Avoids Android 15's shared `dataSync` 6-hour foreground service timeout.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class TravelTransferJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val tripId = params.extras.getString(TravelTransferScheduler.EXTRA_TRIP_ID)
            ?.takeIf(String::isNotBlank)
            ?: return false

        val notificationId = TravelTransferNotifications.notificationIdForTrip(tripId)
        val initialNotification = TravelTransferNotifications.build(
            context = this,
            title = getString(R.string.travel_mode_title),
            contentText = getString(R.string.travel_transfer_preparing),
        )
        setNotification(params, notificationId, initialNotification, JOB_END_NOTIFICATION_POLICY_DETACH)

        val job = serviceScope.launch {
            var reschedule = false
            try {
                val runner = EntryPointAccessors.fromApplication(
                    applicationContext,
                    TravelTransferEntryPoint::class.java,
                ).runner()
                val result = runner.runTripTransfers(tripId) { p ->
                    val pct = if (p.totalTracks > 0) ((p.completedTracks * 100) / p.totalTracks) else null
                    val note = TravelTransferNotifications.build(
                        context = this@TravelTransferJobService,
                        title = p.tripName,
                        contentText = "${p.completedTracks}/${p.totalTracks} · ${p.currentTrackTitle}",
                        progress = pct,
                    )
                    setNotification(params, notificationId, note, JOB_END_NOTIFICATION_POLICY_DETACH)
                }
                reschedule = result == TravelTransferResult.WAITING_FOR_WIFI
            } catch (_: Exception) {
                reschedule = false
            } finally {
                activeJobs.remove(params.jobId)
                jobFinished(params, reschedule)
            }
        }
        activeJobs[params.jobId] = job
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJobs.remove(params.jobId)?.cancel()
        // Reschedule only when stopped due to unmet network constraints rather than user cancellation.
        return params.stopReason == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY ||
            params.stopReason == JobParameters.STOP_REASON_PREEMPT
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
