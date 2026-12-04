package com.chaiandtapri.counter

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Explicit, privacy-limited delivery of the current CT-30 alert count. */
internal object BusinessAlertNotification {
    const val CHANNEL_ID = "business_alerts"
    const val NOTIFICATION_ID = 3001

    enum class Result { POSTED, NO_ALERTS, PERMISSION_REQUIRED, DISABLED }

    fun deliveryAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    fun postCurrentSummary(context: Context, currentAlertCount: Int): Result {
        if (currentAlertCount <= 0) return Result.NO_ALERTS
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.PERMISSION_REQUIRED
        val manager = NotificationManagerCompat.from(context)
        if (!deliveryAvailable(context)) return Result.DISABLED
        createChannel(context)
        val openAlerts = PendingIntent.getActivity(
            context,
            3001,
            Intent(context, BusinessAlertsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Shop reminders need review")
            .setContentText("Open Chai And Tapri OS to review current business alerts.")
            .setContentIntent(openAlerts)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        return Result.POSTED
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Business reminders",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "A private reminder to review current in-app business alerts."
            lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
