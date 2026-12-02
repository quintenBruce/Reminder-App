package com.qcbru.remind.alerts

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.qcbru.remind.MainActivity
import com.qcbru.remind.AlertAccess
import com.qcbru.remind.R
import com.qcbru.remind.data.ReminderAction
import com.qcbru.remind.data.reminderActions
import com.qcbru.remind.RemindApplication
import com.qcbru.remind.data.PostedNotification
import com.qcbru.remind.data.Reminder

object AlertNotifier {
    @Volatile internal var foregroundAlarm: ((String, String, String) -> Unit)? = null
    private const val notificationId = 1
    private const val migrationKey = "one_notification_per_reminder"

    private fun tag(uid: String, reminderId: String) = "remind:$uid:$reminderId"
    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private fun store(context: Context) = (context.applicationContext as RemindApplication).store
    private fun allowed(context: Context) = AlertAccess.snapshot(context, false).notifications

    internal fun isStale(reminder: Reminder?, posted: PostedNotification?, reminderId: String,
        occurrenceId: String, dueAt: Long): Boolean {
        val scheduledAt = occurrenceId.removePrefix("${reminderId}_").toLongOrNull() ?: return true
        if (reminder == null && posted != null) return true
        if (reminder != null && reminder.status != "active") return true
        if (reminder?.lastAcknowledgedScheduledAt == scheduledAt) return true
        if (reminder?.lastScheduledAt == null && reminder?.nextDueAt != null && dueAt != reminder.nextDueAt) return true
        if (reminder?.lastScheduledAt != null && scheduledAt < reminder.lastScheduledAt) return true
        val postedAt = posted?.occurrenceId?.removePrefix("${reminderId}_")?.toLongOrNull()
        return posted != null && postedAt != null && (scheduledAt < postedAt ||
            (scheduledAt == postedAt && dueAt <= posted.dueAt))
    }

    @Synchronized fun show(context: Context, uid: String, title: String, body: String, reminderId: String,
        occurrenceId: String, alertId: String, source: String): Boolean {
        AlertAccess.reconcile(context)
        if (!allowed(context)) return false
        val priority = store(context).reminder(uid, reminderId)?.priority == true
        if (!AlertAccess.snapshot(context, priority).channel && !AlertAccess.snapshot(context, false).channel) return false
        val store = store(context)
        val test = reminderId == "test"
        val dueAt = alertId.removePrefix("${reminderId}_").toLongOrNull()
        if (!test && (dueAt == null || store.hasPendingAction(uid, occurrenceId) ||
                isStale(store.reminder(uid, reminderId), store.postedNotification(uid, reminderId),
                    reminderId, occurrenceId, dueAt))) return false
        val gap = if (test) 0L else 120_000L
        if (!store.claimAlert(uid, alertId, occurrenceId, System.currentTimeMillis(), source, gap)) return false
        if (!post(context, uid, title, body, reminderId, occurrenceId, alertId, silent = false)) {
            store.releaseAlert(uid, alertId)
            return false
        }
        if (!test) store.savePostedNotification(uid, reminderId, PostedNotification(occurrenceId, dueAt!!, alertId))
        if (priority) foregroundAlarm?.invoke(uid, reminderId, occurrenceId)
        return true
    }

    private fun post(context: Context, uid: String, title: String, body: String, reminderId: String,
        occurrenceId: String, alertId: String, silent: Boolean): Boolean {
        val identity = Uri.encode("$uid/$reminderId/$occurrenceId/$alertId")
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = Uri.parse("remind://open/$identity")
            putExtra("reminderId", reminderId)
            putExtra("uid", uid)
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reminder = store(context).reminder(uid, reminderId)
        val priority = reminder?.priority == true
        val usePriorityChannel = priority && AlertAccess.snapshot(context, true).channel
        val notification = NotificationCompat.Builder(context, AlertAccess.channelId(usePriorityChannel))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(body.takeIf { it.isNotBlank() })
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
            .setContentIntent(open)
        if (usePriorityChannel && !silent) {
            val alarm = PendingIntent.getActivity(context, 0, Intent(context, PriorityAlarmActivity::class.java).apply {
                data = Uri.parse("remind://priority/$identity")
                putExtra("uid", uid); putExtra("reminderId", reminderId); putExtra("occurrenceId", occurrenceId)
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            notification.setCategory(NotificationCompat.CATEGORY_ALARM).setContentIntent(alarm)
            if (Build.VERSION.SDK_INT < 34 || manager(context).canUseFullScreenIntent()) notification.setFullScreenIntent(alarm, true)
        }
        if (silent) notification.setSilent(true)
        val scheduledAt = occurrenceId.substringAfterLast('_').toLongOrNull()
        val choices = if (scheduledAt != null) reminder?.let { reminderActions(it, scheduledAt) } else null
        val buttons = choices?.let { values -> values.filter { it.id != "snooze" }.take(2) + values.last() }
            ?: listOf(ReminderAction("done", "Done"), ReminderAction("snooze", "Remind me later"))
        if (reminderId != "test") for ((action, label) in buttons) {
            if (action == "snooze") {
                val later = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    data = Uri.parse("remind://later/$identity")
                    putExtra("uid", uid); putExtra("reminderId", reminderId)
                    putExtra("occurrenceId", occurrenceId)
                }
                notification.addAction(0, "Remind me later", PendingIntent.getActivity(context,
                    0, later, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                continue
            }
            val intent = Intent(context, ActionReceiver::class.java).apply {
                this.action = "com.qcbru.remind.$action"
                data = Uri.parse("remind://action/$identity/$action")
                putExtra("uid", uid); putExtra("reminderId", reminderId)
                putExtra("occurrenceId", occurrenceId); putExtra("alertId", alertId)
                putExtra("actionName", action)
            }
            val pending = PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            notification.addAction(0, label, pending)
        }
        return try {
            manager(context).notify(tag(uid, reminderId), notificationId, notification.build())
            true
        } catch (_: SecurityException) {
            AlertAccess.reconcile(context)
            // Fullscreen access may have changed between checking and posting.
            try {
                if (!allowed(context)) false else {
                    notification.setFullScreenIntent(null, false)
                    manager(context).notify(tag(uid, reminderId), notificationId, notification.build())
                    true
                }
            } catch (_: SecurityException) { false }
        }
    }

    fun cancel(context: Context, uid: String, reminderId: String) {
        manager(context).cancel(tag(uid, reminderId), notificationId)
    }

    /** A server snapshot can remove obsolete notifications, but never recreates a swiped one. */
    fun reconcile(context: Context, uid: String, reminders: List<Reminder>) {
        val current = reminders.associateBy { it.id }
        for ((id, posted) in store(context).postedNotifications(uid)) {
            val reminder = current[id]
            val postedAt = posted.occurrenceId.removePrefix("${id}_").toLongOrNull()
            val resetSchedule = reminder != null && reminder.lastScheduledAt == null && reminder.nextDueAt != posted.dueAt
            if (reminder == null || reminder.status != "active" || resetSchedule ||
                (reminder.lastScheduledAt != null && postedAt != null && reminder.lastScheduledAt > postedAt) ||
                (reminder.lastScheduledAt == postedAt && !reminder.currentAlert)) cancel(context, uid, id)
            if (resetSchedule) store(context).removePostedNotification(uid, id)
        }
    }

    /** Clears timestamp-based legacy IDs once, then silently restores cached unanswered alerts. */
    fun migrate(context: Context) {
        val migration = context.getSharedPreferences("notification_migration", Context.MODE_PRIVATE)
        if (migration.getBoolean(migrationKey, false)) return
        manager(context).cancelAll()
        val uid = context.getSharedPreferences("remind", Context.MODE_PRIVATE).getString("uid", null)
        if (uid != null && allowed(context)) {
            val store = store(context)
            for (reminder in store.reminders(uid).filter { it.status == "active" && it.currentAlert }) {
                val occurrenceId = reminder.occurrenceId ?: continue
                val sentAt = reminder.lastSentAt ?: continue
                val alertId = "${reminder.id}_$sentAt"
                post(context, uid, reminder.title, reminder.notes, reminder.id, occurrenceId, alertId, silent = true)
                store.savePostedNotification(uid, reminder.id, PostedNotification(occurrenceId, sentAt, alertId))
            }
        }
        migration.edit().putBoolean(migrationKey, true).apply()
    }
}
