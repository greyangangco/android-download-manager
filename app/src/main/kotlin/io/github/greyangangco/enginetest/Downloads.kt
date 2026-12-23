package io.github.greyangangco.enginetest

import android.app.ActivityManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import java.io.File

/** Everything the screen and the notification can do with a download. */
object Downloads {
    private const val JOB_ID = 1

    /** Unfinished files, private to the app. */
    fun folder(context: Context) = File(context.filesDir, "downloads")

    /** Replaces the last download. Call while the app is on screen, as Android requires. */
    fun start(context: Context, link: String) {
        check(DownloadStore.current?.status?.isActive != true) { "A download is still running" }
        clear(context)
        DownloadStore.set(Download(link))
        schedule(context)
    }

    /** Call while the app is on screen, as Android requires. */
    fun resume(context: Context) {
        Notifications.clearResult(context)
        DownloadStore.update { it.copy(status = Status.WAITING, message = null) }
        schedule(context)
    }

    fun pause(context: Context) {
        if (DownloadJobService.pauseRunning()) return
        jobs(context).cancel(JOB_ID)
        DownloadStore.update { if (it.status.isActive) it.copy(status = Status.PAUSED) else it }
        Notifications.showResult(context, DownloadStore.current)
    }

    /** Forgets a stopped download and its unfinished file. A file saved in Downloads stays. */
    fun clear(context: Context) {
        folder(context).deleteRecursively()
        DownloadStore.set(null)
        DownloadStore.progress = null
        Notifications.clearResult(context)
    }

    /** Call when the app opens. Catches up with what happened while it was closed. */
    fun reconcile(context: Context) {
        if (DownloadStore.current?.status?.isActive != true || DownloadJobService.isRunning) return
        // Some phones shut an app down completely when it is swiped away, and Android then drops
        // its job. Nobody asked for a pause, so continue.
        val lastClosed = if (jobs(context).getPendingJob(JOB_ID) == null) whyClosed(context) else null
        DownloadStore.update { it.copy(status = Status.WAITING, lastClosed = lastClosed ?: it.lastClosed) }
        // If Android still has the job, scheduling again skips the wait it adds after interruptions.
        schedule(context)
    }

    private fun whyClosed(context: Context): String {
        val exit = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return "unknown"
        return "reason ${exit.reason}, ${exit.description ?: "no details"}"
    }

    private fun schedule(context: Context) {
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, DownloadJobService::class.java))
            .setUserInitiated(true)
            // Wi-Fi with working internet. Unlike a NetworkRequest, this also allows a VPN.
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .build()
        if (jobs(context).schedule(job) != JobScheduler.RESULT_SUCCESS) {
            DownloadStore.update {
                it.copy(status = Status.FAILED, message = "Android did not allow the download to start.")
            }
        }
    }

    private fun jobs(context: Context) = context.getSystemService(JobScheduler::class.java)
}
