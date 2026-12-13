package com.torchons.app.notifications

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import com.torchons.app.R

/**
 * The app's Android notification channels, grouped in three categories.
 *
 * The ids are a contract with the server (backend/app/services/push_channels.py): a push names
 * its channel through `android.notification.channel_id`, word for word. Channels are created at
 * startup ([ensureChannels], idempotent); the three channels of earlier versions are deleted.
 */
object NotificationChannels {
    const val REMINDERS_DAILY = "reminders_daily"
    const val REMINDERS_OVERDUE = "reminders_overdue"
    const val REMINDERS_TODAY = "reminders_today"
    const val ACTIVITY_SOLO = "activity_solo"
    const val ACTIVITY_WITH_ME = "activity_with_me"
    const val ACTIVITY_WITHOUT_ME = "activity_without_me"
    const val REQUESTS_ASSIGNED = "requests_assigned"
    const val REQUESTS_REVOTE = "requests_revote"
    const val REQUESTS_REVOTE_ANSWERED = "requests_revote_answered"

    private const val GROUP_REMINDERS = "group_reminders"
    private const val GROUP_ACTIVITY = "group_activity"
    private const val GROUP_REQUESTS = "group_requests"

    /** Channels created by earlier versions, now replaced. */
    private val LEGACY_CHANNEL_IDS = listOf("torchons_push", "torchons_daily", "torchons_overdue")

    private data class ChannelSpec(
        val id: String,
        val group: String,
        @StringRes val name: Int,
        @StringRes val description: Int,
    )

    private val SPECS = listOf(
        ChannelSpec(
            REMINDERS_DAILY, GROUP_REMINDERS,
            R.string.notif_channel_reminders_daily_name, R.string.notif_channel_reminders_daily_desc,
        ),
        ChannelSpec(
            REMINDERS_OVERDUE, GROUP_REMINDERS,
            R.string.notif_channel_reminders_overdue_name, R.string.notif_channel_reminders_overdue_desc,
        ),
        ChannelSpec(
            REMINDERS_TODAY, GROUP_REMINDERS,
            R.string.notif_channel_reminders_today_name, R.string.notif_channel_reminders_today_desc,
        ),
        ChannelSpec(
            ACTIVITY_SOLO, GROUP_ACTIVITY,
            R.string.notif_channel_activity_solo_name, R.string.notif_channel_activity_solo_desc,
        ),
        ChannelSpec(
            ACTIVITY_WITH_ME, GROUP_ACTIVITY,
            R.string.notif_channel_activity_with_me_name, R.string.notif_channel_activity_with_me_desc,
        ),
        ChannelSpec(
            ACTIVITY_WITHOUT_ME, GROUP_ACTIVITY,
            R.string.notif_channel_activity_without_me_name, R.string.notif_channel_activity_without_me_desc,
        ),
        ChannelSpec(
            REQUESTS_ASSIGNED, GROUP_REQUESTS,
            R.string.notif_channel_requests_assigned_name, R.string.notif_channel_requests_assigned_desc,
        ),
        ChannelSpec(
            REQUESTS_REVOTE, GROUP_REQUESTS,
            R.string.notif_channel_requests_revote_name, R.string.notif_channel_requests_revote_desc,
        ),
        ChannelSpec(
            REQUESTS_REVOTE_ANSWERED, GROUP_REQUESTS,
            R.string.notif_channel_requests_revote_answered_name,
            R.string.notif_channel_requests_revote_answered_desc,
        ),
    )

    private val KNOWN_IDS = SPECS.map { it.id }.toSet()

    /** Creates the three groups and nine channels, and deletes the legacy channels. Idempotent. */
    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannelGroups(
            listOf(
                NotificationChannelGroup(GROUP_REMINDERS, context.getString(R.string.notif_group_reminders)),
                NotificationChannelGroup(GROUP_ACTIVITY, context.getString(R.string.notif_group_activity)),
                NotificationChannelGroup(GROUP_REQUESTS, context.getString(R.string.notif_group_requests)),
            ),
        )
        manager.createNotificationChannels(
            SPECS.map { spec ->
                NotificationChannel(spec.id, context.getString(spec.name), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply {
                        description = context.getString(spec.description)
                        group = spec.group
                    }
            },
        )
        LEGACY_CHANNEL_IDS.forEach { manager.deleteNotificationChannel(it) }
    }

    /**
     * The channel a received push goes to while the app is in the foreground: the `channel_id`
     * the server named when this app knows it, else a fallback from the data `type`.
     */
    fun channelFor(serverChannelId: String?, dataType: String?): String = when {
        serverChannelId in KNOWN_IDS -> serverChannelId!!
        dataType == "revote_answered" -> REQUESTS_REVOTE_ANSWERED
        dataType == "revote" -> REQUESTS_REVOTE
        dataType?.startsWith("today") == true -> REQUESTS_ASSIGNED
        else -> ACTIVITY_SOLO
    }

    /**
     * True when the member blocked this channel in Android's own settings, or its whole group:
     * blocking a group leaves each channel's importance untouched.
     */
    fun isBlocked(context: Context, channelId: String): Boolean {
        val manager = NotificationManagerCompat.from(context)
        val channel = manager.getNotificationChannelCompat(channelId) ?: return false
        if (channel.importance == NotificationManagerCompat.IMPORTANCE_NONE) return true
        val groupId = channel.group ?: return false
        return manager.getNotificationChannelGroupCompat(groupId)?.isBlocked == true
    }
}
