package io.github.greyangangco.enginetest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

object Notifications {
    const val PROGRESS_ID = 1
    private const val RESULT_ID = 2
    private const val CHANNEL = "downloads"

    fun createChannel(context: Context) {
        manager(context).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun progress(context: Context, download: Download?): Notification {
        val total = download?.total ?: 0L
        val percent = if (total > 0) (download!!.downloaded * 100 / total).toInt() else 0
        val saving = download?.status == Status.SAVING
        val builder = base(context, download)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentText(if (saving) "Saving to Downloads" else if (total > 0) "$percent%" else "Starting")
            .setProgress(100, percent, saving || total == 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (!saving) {
            val pause = PendingIntent.getBroadcast(
                context, 0, Intent(context, PauseReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            val icon = Icon.createWithResource(context, android.R.drawable.ic_media_pause)
            builder.addAction(Notification.Action.Builder(icon, "Pause", pause).build())
        }
        return builder.build()
    }

    fun updateProgress(context: Context, download: Download?) =
        manager(context).notify(PROGRESS_ID, progress(context, download))

    /** Says how a download stopped. */
    fun showResult(context: Context, download: Download?) {
        val text = when (download?.status) {
            Status.DONE -> "Saved to Downloads"
            Status.PAUSED -> "Paused. Tap to open the app and resume."
            Status.FAILED -> download.message ?: "Failed"
            Status.WAITING -> "Waiting for Wi-Fi, then it continues by itself"
            else -> return
        }
        val notification = base(context, download)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        manager(context).notify(RESULT_ID, notification)
    }

    fun clearResult(context: Context) = manager(context).cancel(RESULT_ID)

    private fun base(context: Context, download: Download?): Notification.Builder {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, CHANNEL)
            .setContentTitle(download?.fileName ?: "Download")
            .setContentIntent(open)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}

/** The Pause button in the notification. */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Downloads.pause(context)
}
