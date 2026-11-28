package com.qcbru.remind

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.qcbru.remind.data.Proposal
import com.qcbru.remind.data.Reminder

internal fun effectiveProposalPriority(proposal: Proposal, reminders: List<Reminder>): Boolean {
    val target = reminders.find { it.id == proposal.targetId }
    return if (proposal.action == "snooze") target?.priority ?: proposal.priority
        else target?.priorityOverride ?: proposal.priority
}

enum class AlertCapability(val title: String, val explanation: String) {
    NOTIFICATIONS("Allow notifications", "Remind needs notification access to deliver your reminders."),
    CHANNEL("Enable reminder notifications", "Enable this reminder's notification category in Android settings."),
    EXACT_ALARMS("Allow alarms and reminders", "Priority reminders need exact-alarm access to ring on time."),
    FULLSCREEN("Allow fullscreen alarms", "Priority reminders need fullscreen access to show the alarm when your phone is locked.")
}

data class AlertAccessSnapshot(val notifications: Boolean, val channel: Boolean,
    val exactAlarms: Boolean, val fullscreen: Boolean) {
    fun missing(priority: Boolean): List<AlertCapability> = buildList {
        if (!notifications) add(AlertCapability.NOTIFICATIONS)
        if (!channel) add(AlertCapability.CHANNEL)
        if (priority && !exactAlarms) add(AlertCapability.EXACT_ALARMS)
        if (priority && !fullscreen) add(AlertCapability.FULLSCREEN)
    }
}

enum class PermissionOperationKind { CONFIRM, PRIORITY, TEST, REPAIR }
data class PermissionOperation(val kind: PermissionOperationKind, val uid: String,
    val priority: Boolean, val proposalId: String? = null, val conversationId: String? = null,
    val reminderId: String? = null, val version: Long? = null, val override: Boolean? = null,
    val proposalPriority: Boolean = priority) {
    fun isCurrent(state: RemindUiState): Boolean = state.uid == uid && when (kind) {
        PermissionOperationKind.CONFIRM -> proposalId != null && state.conversationId == conversationId &&
            state.proposal?.id == proposalId && state.proposal.priority == proposalPriority &&
            effectiveProposalPriority(state.proposal, state.reminders) == priority
        PermissionOperationKind.PRIORITY -> state.reminders.any { it.id == reminderId && it.version == version }
        else -> true
    }
}
data class PermissionFlow(val operation: PermissionOperation, val capability: AlertCapability,
    val launched: Boolean = false, val denied: Boolean = false) {
    fun returned(state: RemindUiState, missing: List<AlertCapability>): PermissionReturn = when {
        !launched -> PermissionReturn.IGNORE
        !operation.isCurrent(state) -> PermissionReturn.CANCEL
        capability in missing -> PermissionReturn.DENIED
        else -> PermissionReturn.CONTINUE
    }
}
enum class PermissionReturn { IGNORE, CANCEL, DENIED, CONTINUE }

object AlertAccess {
    const val REPAIR_ACTION = "com.qcbru.remind.REPAIR_ALERT_ACCESS"
    private const val WARNING_TAG = "remind-access"
    private const val WARNING_ID = 20
    fun channelId(priority: Boolean) = if (priority) "priority_alarms" else "reminders"

    fun snapshot(context: Context, priority: Boolean): AlertAccessSnapshot {
        val manager = context.getSystemService(NotificationManager::class.java)
        return AlertAccessSnapshot(
            manager.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED),
            manager.getNotificationChannel(channelId(priority))?.importance != NotificationManager.IMPORTANCE_NONE,
            Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
            Build.VERSION.SDK_INT < 34 || manager.canUseFullScreenIntent())
    }

    fun missing(context: Context, priority: Boolean) = snapshot(context, priority).missing(priority)

    /** One warning per permission-loss episode; dismissing it does not cause repeated posts. */
    fun reconcile(context: Context): List<AlertCapability> {
        val uid = context.getSharedPreferences("remind", Context.MODE_PRIVATE).getString("uid", null)
        val reminders = uid?.let { (context.applicationContext as RemindApplication).store.reminders(it).filter { r -> r.active } }.orEmpty()
        val issues = reminders.flatMap { missing(context, it.priority) }.distinct()
        val priorityIssues = if (reminders.any { it.priority }) missing(context, true) else emptyList()
        val manager = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences("alert_access", Context.MODE_PRIVATE)
        if (priorityIssues.isEmpty()) {
            manager.cancel(WARNING_TAG, WARNING_ID)
            prefs.edit().remove("warning").apply()
        } else if (snapshot(context, false).notifications && uid != null) {
            val fingerprint = "$uid:${priorityIssues.joinToString { it.name }}"
            if (prefs.getString("warning", null) != fingerprint) {
                manager.createNotificationChannel(NotificationChannel("permission_issues", "Alert access", NotificationManager.IMPORTANCE_DEFAULT))
                if (manager.getNotificationChannel("permission_issues")?.importance != NotificationManager.IMPORTANCE_NONE) {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        action = REPAIR_ACTION
                        data = Uri.parse("remind://permissions/${Uri.encode(uid)}")
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra("uid", uid)
                    }
                    val pending = PendingIntent.getActivity(context, WARNING_ID, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    val text = priorityIssues.joinToString { it.title.removePrefix("Allow ").removePrefix("Enable ") }
                    try {
                        manager.notify(WARNING_TAG, WARNING_ID, NotificationCompat.Builder(context, "permission_issues")
                            .setSmallIcon(R.drawable.ic_notification).setContentTitle("Priority alerts need permission")
                            .setContentText("Tap to restore: $text").setStyle(NotificationCompat.BigTextStyle().bigText("Tap to restore: $text"))
                            .setContentIntent(pending).setAutoCancel(true).setOnlyAlertOnce(true).setSilent(true).build())
                        prefs.edit().putString("warning", fingerprint).apply()
                    } catch (_: SecurityException) { /* The in-app recovery remains available. */ }
                }
            }
        }
        return issues
    }
}
