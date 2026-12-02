package com.qcbru.remind.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.qcbru.remind.RemindApplication
import com.qcbru.remind.data.RemindRepository

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uid = intent.getStringExtra("uid") ?: return
        val id = intent.getStringExtra("reminderId") ?: return
        val occurrenceId = intent.getStringExtra("occurrenceId") ?: return
        val alertId = intent.getStringExtra("alertId") ?: return
        val action = intent.getStringExtra("actionName")?.takeIf { it in setOf("done", "skip", "done_month", "done_week", "done_window") } ?: return
        val repo = RemindRepository(context)
        if (repo.cachedUid() != uid) return
        val store = (context.applicationContext as RemindApplication).store
        val reminder = store.reminder(uid, id) ?: return
        val scheduledAt = occurrenceId.removePrefix("${id}_").toLongOrNull() ?: return
        if (reminder.lastAcknowledgedScheduledAt == scheduledAt ||
            (reminder.lastScheduledAt != null && scheduledAt < reminder.lastScheduledAt) ||
            store.postedNotification(uid, id)?.occurrenceId != occurrenceId) return
        val local = store.isLocalAlert(uid, alertId) ||
            store.alertIds(uid, occurrenceId).any { store.isLocalAlert(uid, it) }
        repo.queueAction(uid, id, occurrenceId, action, local)
        AlertNotifier.cancel(context, uid, id)
    }
}
