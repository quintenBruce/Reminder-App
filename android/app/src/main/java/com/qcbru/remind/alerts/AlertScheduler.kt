package com.qcbru.remind.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import com.qcbru.remind.MainActivity
import com.qcbru.remind.R
import android.content.Context
import android.content.Intent
import android.os.Build
import com.qcbru.remind.RemindApplication
import com.qcbru.remind.AlertAccess
import com.qcbru.remind.data.Reminder

class AlertScheduler(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val store = (context.applicationContext as RemindApplication).store

    private val failures = context.getSharedPreferences("schedule_failures", Context.MODE_PRIVATE)

    fun failedIds(uid: String): Set<String> = failures.getStringSet(uid, emptySet()).orEmpty()

    fun reschedule(uid: String) {
        for (reminder in store.reminders(uid)) schedule(uid, reminder)
    }

    fun schedule(uid: String, reminder: Reminder): Boolean {
        AlertAccess.reconcile(context)
        val due = reminder.nextDueAt ?: return false
        if (!reminder.active) return false
        val intent = alarm(uid, reminder.id, due)
        val fireAt = maxOf(System.currentTimeMillis() + 1_000L, due + if (reminder.priority || reminder.version == 0L) 0L else 90_000L)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms())
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, intent)
            else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, intent)
        } catch (_: SecurityException) {
            if (runCatching { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, intent) }.isFailure)
                return false
            AlertAccess.reconcile(context)
        } catch (_: IllegalStateException) { return false }
        if (reminder.id in failedIds(uid)) {
            failures.edit().putStringSet(uid, failedIds(uid) - reminder.id).apply()
            context.getSystemService(NotificationManager::class.java).cancel("schedule:$uid:${reminder.id}", 1)
        }
        return true
    }

    fun reportFailure(uid: String, reminder: Reminder) {
        failures.edit().putStringSet(uid, failedIds(uid) + reminder.id).apply()
        val retry = Intent(context, MainActivity::class.java).apply {
            data = android.net.Uri.parse("remind://retry-schedule/$uid/${reminder.id}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("uid", uid)
            putExtra("reminderId", reminder.id)
        }
        val open = PendingIntent.getActivity(context, 0, retry,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (AlertAccess.snapshot(context, false).notifications) {
            try {
                context.getSystemService(NotificationManager::class.java).notify("schedule:$uid:${reminder.id}", 1,
                    NotificationCompat.Builder(context, AlertAccess.channelId(false))
                        .setSmallIcon(R.drawable.ic_notification).setContentTitle("Couldn't schedule reminder")
                        .setContentText(reminder.title).setContentIntent(open).setAutoCancel(true)
                        .addAction(0, "Retry", open).build())
            } catch (_: SecurityException) { /* Retry is also available in Reminders. */ }
        }
    }

    fun cancelAll(uid: String) {
        for (reminder in store.reminders(uid)) reminder.nextDueAt?.let { alarms.cancel(alarm(uid, reminder.id, it)) }
    }

    private fun alarm(uid: String, reminderId: String, due: Long): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = "com.qcbru.remind.ALARM"
            data = android.net.Uri.parse("remind://alarm/$uid/$reminderId/$due")
            putExtra("uid", uid); putExtra("reminderId", reminderId); putExtra("dueAt", due)
        }
        return PendingIntent.getBroadcast(context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
