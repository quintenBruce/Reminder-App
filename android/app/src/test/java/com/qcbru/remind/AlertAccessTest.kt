package com.qcbru.remind

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.qcbru.remind.alerts.AlertNotifier
import com.qcbru.remind.data.Proposal
import com.qcbru.remind.data.Reminder
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = RemindApplication::class)
class AlertAccessTest {
    private val proposal = Proposal("p", "create", "", emptyList(), null, null, priority = true)
    private val state = RemindUiState(uid = "a", conversationId = "c", proposal = proposal)
    private val operation = PermissionOperation(PermissionOperationKind.CONFIRM, "a", true, "p", "c")

    @Test fun normalAndPriorityRequirementsAreOrdered() {
        val denied = AlertAccessSnapshot(false, false, false, false)
        assertEquals(listOf(AlertCapability.NOTIFICATIONS, AlertCapability.CHANNEL), denied.missing(false))
        assertEquals(AlertCapability.entries, denied.missing(true))
        assertEquals(emptyList<AlertCapability>(), AlertAccessSnapshot(true, true, false, false).missing(false))
        assertEquals(listOf(AlertCapability.EXACT_ALARMS, AlertCapability.FULLSCREEN), AlertAccessSnapshot(true, true, false, false).missing(true))
        assertTrue(AlertAccessSnapshot(true, true, true, true).missing(true).isEmpty())
    }

    @Test fun deniedOrCanceledSettingsCannotSaveAndDuplicateCallbacksAreIgnored() {
        val flow = PermissionFlow(operation, AlertCapability.EXACT_ALARMS, launched = true)
        assertEquals(PermissionReturn.DENIED, flow.returned(state, listOf(AlertCapability.EXACT_ALARMS)))
        assertEquals(PermissionReturn.IGNORE, flow.copy(launched = false, denied = true).returned(state, emptyList()))
        assertEquals(PermissionReturn.CONTINUE, flow.returned(state, listOf(AlertCapability.FULLSCREEN)))
        assertEquals(PermissionReturn.CONTINUE, flow.returned(state, emptyList()))
    }

    @Test fun changedAccountProposalOrPriorityCancelsContinuation() {
        val flow = PermissionFlow(operation, AlertCapability.FULLSCREEN, launched = true)
        for (changed in listOf(state.copy(uid = "b"), state.copy(conversationId = "new"),
            state.copy(proposal = proposal.copy(id = "new")), state.copy(proposal = proposal.copy(priority = false)),
            RemindUiState())) {
            assertEquals(PermissionReturn.CANCEL, flow.returned(changed, emptyList()))
        }
        assertEquals(PermissionReturn.CONTINUE, flow.copy().returned(state.copy(), emptyList()))
    }

    private fun reminder() = Reminder("r", "Plants", "", JSONObject("""{"kind":"once","at":"2026-12-01T12:00:00Z"}"""),
        "active", 100L, null, null, null, null, null, 1, 0, priority = true, sharedPriority = true)

    @Test fun priorityOverrideRejectsChangedReminderAndPreservesSharedDefault() {
        val reminder = reminder().copy(priority = false, priorityOverride = false)
        val op = PermissionOperation(PermissionOperationKind.PRIORITY, "a", true, reminderId = "r", version = 1)
        assertTrue(op.isCurrent(state.copy(reminders = listOf(reminder))))
        assertFalse(op.isCurrent(state.copy(reminders = listOf(reminder.copy(version = 2)))))
        assertTrue(Reminder.fromJson(reminder.asJson()).sharedPriority)
    }

    @Test fun sharedEditsUseThisPhonesPriorityOverride() {
        val target = reminder().copy(priorityOverride = true)
        val edit = proposal.copy(action = "edit", targetId = target.id, priority = false)
        assertTrue(effectiveProposalPriority(edit, listOf(target)))
        val op = PermissionOperation(PermissionOperationKind.CONFIRM, "a", true, "p", "c", proposalPriority = false)
        assertTrue(op.isCurrent(state.copy(proposal = edit, reminders = listOf(target))))
        assertFalse(op.isCurrent(state.copy(proposal = edit, reminders = listOf(target.copy(priorityOverride = false)))))
    }

    @Test fun blockedNotificationsDoNotConsumeAnAlert() {
        val context = RuntimeEnvironment.getApplication() as RemindApplication
        Shadows.shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.store.saveReminder("a", reminder())
        assertFalse(AlertNotifier.show(context, "a", "Plants", "", "r", "r_100", "r_100", "local"))
        assertFalse(context.store.hasAlert("a", "r_100"))
    }

    @Test @Config(sdk = [28]) fun olderAndroidDoesNotRequestUnavailableSpecialAccess() {
        val context = RuntimeEnvironment.getApplication()
        val missing = AlertAccess.missing(context, true)
        assertFalse(missing.contains(AlertCapability.EXACT_ALARMS))
        assertFalse(missing.contains(AlertCapability.FULLSCREEN))
    }

    @Test fun blockedPriorityChannelFallsBackWithoutLosingReminderActions() {
        val context = RuntimeEnvironment.getApplication() as RemindApplication
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.store.saveReminder("a", reminder())
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel("priority_alarms")
        manager.createNotificationChannel(NotificationChannel("priority_alarms", "Priority", NotificationManager.IMPORTANCE_NONE))
        assertTrue(AlertNotifier.show(context, "a", "Plants", "", "r", "r_100", "r_100", "push"))
        val notification = manager.activeNotifications.first { it.tag == "remind:a:r" }.notification
        assertEquals("reminders", notification.channelId)
        assertEquals(listOf("Done", "Remind me later"), notification.actions.map { it.title.toString() })
    }

    @Test fun warningIsDeduplicatedAndRemovedWhenNoPriorityReminderNeedsIt() {
        val context = RuntimeEnvironment.getApplication() as RemindApplication
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.getSharedPreferences("remind", Context.MODE_PRIVATE).edit().putString("uid", "a").commit()
        context.store.saveReminder("a", reminder())
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel("priority_alarms")
        manager.createNotificationChannel(NotificationChannel("priority_alarms", "Priority", NotificationManager.IMPORTANCE_NONE))
        assertTrue(AlertAccess.missing(context, true).contains(AlertCapability.CHANNEL))
        AlertAccess.reconcile(context)
        assertEquals(1, manager.activeNotifications.count { it.tag == "remind-access" })
        val warning = manager.activeNotifications.first { it.tag == "remind-access" }
        val intent = Shadows.shadowOf(warning.notification.contentIntent).savedIntent
        assertEquals(AlertAccess.REPAIR_ACTION, intent.action)
        assertEquals("a", intent.getStringExtra("uid"))
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        manager.cancel("remind-access", 20)
        AlertAccess.reconcile(context)
        assertEquals(0, manager.activeNotifications.count { it.tag == "remind-access" })
        context.store.saveReminder("a", reminder().copy(priority = false))
        AlertAccess.reconcile(context)
        assertFalse(context.getSharedPreferences("alert_access", Context.MODE_PRIVATE).contains("warning"))
    }
}
