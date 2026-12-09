package com.openakorn.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object ProbeTargetNotifications {
    private const val CHANNEL_ID = "probe_target"
    private const val PIT_CHANNEL_ID = "pit_target"
    private const val PIT_NOTIFICATION_ID = 17410
    private const val PROBE_1_NOTIFICATION_ID = 17411
    private const val PROBE_2_NOTIFICATION_ID = 17412

    fun canPost(context: Context): Boolean {
        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val manager = context.getSystemService(NotificationManager::class.java)
        return permissionGranted && manager?.areNotificationsEnabled() == true
    }

    fun showReached(
        context: Context,
        event: ProbeTargetReached,
        displayUnit: DisplayUnit = DisplayUnit.CELSIUS,
    ) {
        if (!canPost(context)) return
        createChannel(context)
        val target = temperatureForDisplay(event.targetC, event.targetF, event.nativeUnit, displayUnit) ?: return
        val requestCode = if (event.probeNumber == 1) PROBE_1_NOTIFICATION_ID else PROBE_2_NOTIFICATION_ID
        val notificationId = requestCode
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                requestCode + 10,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(context.getString(R.string.probe_target_notification_title, event.probeNumber))
            .setContentText(
                context.getString(
                    R.string.probe_target_notification_body,
                    target,
                    displayUnit.suffix,
                ),
            )
            .setCategory(Notification.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .apply { contentIntent?.let { setContentIntent(it) } }
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(notificationId, notification)
    }

    fun showPitTargetReached(
        context: Context,
        event: PitTargetReached,
        displayUnit: DisplayUnit = DisplayUnit.CELSIUS,
    ) {
        if (!canPost(context)) return
        createPitChannel(context)
        val target = temperatureForDisplay(event.targetC, event.targetF, event.nativeUnit, displayUnit) ?: return
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                PIT_NOTIFICATION_ID + 10,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val notification = Notification.Builder(context, PIT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(context.getString(R.string.pit_target_notification_title))
            .setContentText(context.getString(R.string.pit_target_notification_body, target, displayUnit.suffix))
            .setCategory(Notification.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .apply { contentIntent?.let { setContentIntent(it) } }
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(PIT_NOTIFICATION_ID, notification)
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.apply {
            cancel(PROBE_1_NOTIFICATION_ID)
            cancel(PROBE_2_NOTIFICATION_ID)
        }
    }

    fun cancelPitTarget(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(PIT_NOTIFICATION_ID)
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.probe_target_notification_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.probe_target_notification_channel_description)
            },
        )
    }

    private fun createPitChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                PIT_CHANNEL_ID,
                context.getString(R.string.pit_target_notification_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.pit_target_notification_channel_description)
            },
        )
    }
}
