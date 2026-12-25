package com.jssdevops.weightsync.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import com.jssdevops.weightsync.R
import com.jssdevops.weightsync.ui.MainActivity

/** The app's only two notifications. Successful syncs and a Homey that is briefly offline stay silent. */
class Notifications(private val context: Context) : Alerts {
    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun weightWaiting() = show(
        WEIGHT_WAITING_ID,
        R.string.permission_title,
        R.string.notification_waiting_text,
        R.string.notification_waiting_action,
    )

    override fun clearWeightWaiting() = manager.cancel(WEIGHT_WAITING_ID)

    override fun noContact() = show(
        NO_CONTACT_ID,
        R.string.no_contact_title,
        R.string.notification_no_contact_text,
        R.string.notification_no_contact_action,
    )

    override fun clearNoContact() = manager.cancel(NO_CONTACT_ID)

    private fun show(id: Int, @StringRes title: Int, @StringRes text: Int, @StringRes action: Int) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return // The app shows the same problem the next time it is opened.
        }
        // The app opens on the screen for the current problem, so both notifications share one intent.
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            id,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(title))
                .setContentText(context.getString(text))
                .setContentIntent(open)
                .addAction(0, context.getString(action), open)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "problems"
        private const val WEIGHT_WAITING_ID = 1
        private const val NO_CONTACT_ID = 2

        fun createChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }
}
