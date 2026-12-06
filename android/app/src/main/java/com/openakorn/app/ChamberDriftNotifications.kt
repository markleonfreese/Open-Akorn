package com.openakorn.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object ChamberDriftNotifications {
    private const val CHANNEL_ID = "chamber_drift"
    private const val HIGH_ID = 17501
    private const val LOW_ID = 17502
    private const val TEST_ID = 17503

    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    fun show(context: Context, event: ChamberDriftEvent, unit: DisplayUnit) {
        if (!canPost(context)) return
        createChannel(context)
        val isHigh = event.direction == Direction.HIGH
        post(
            context,
            if (isHigh) HIGH_ID else LOW_ID,
            context.getString(if (isHigh) R.string.chamber_high_title else R.string.chamber_low_title),
            context.getString(
                R.string.chamber_drift_body,
                String.format(java.util.Locale.getDefault(), "%.1f", unit.fromCelsius(event.thresholdC)),
                unit.suffix,
            ),
        )
    }

    fun showTest(context: Context) {
        if (!canPost(context)) return
        createChannel(context)
        post(context, TEST_ID, context.getString(R.string.chamber_test_title), context.getString(R.string.chamber_test_body))
    }

    private fun post(context: Context, id: Int, title: String, body: String) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(context, id, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(Notification.CATEGORY_STATUS)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .apply { contentIntent?.let { setContentIntent(it) } }
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(id, notification)
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.chamber_alert_channel), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = context.getString(R.string.chamber_alert_channel_description) },
        )
    }
}
