package com.qcbru.remind

import android.app.Application
import android.content.Context
import com.qcbru.remind.data.LocalStore
import com.qcbru.remind.data.PendingAction
import com.qcbru.remind.data.Reminder
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalStoreTest {
    private lateinit var store: LocalStore

    @Before fun open() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("remind.db")
        store = LocalStore(context)
    }
    @After fun close() { store.close() }

    private fun reminder(id: String) = Reminder(id, id, "", JSONObject("""{"kind":"once","at":"2026-11-03T20:00:00Z"}"""),
        "active", 1L, null, null, null, null, null, 1L, 0L)

    @Test fun monthlyRangesSurviveOfflineReload() {
        val rule = JSONObject("""{"kind":"monthly_ranges","timeZone":"UTC","startAt":"2026-01-01T00:00:00Z",
            "hour":9,"minute":0,"ranges":[{"startDay":1,"endDay":10,"everyDays":2},{"startDay":10,"endDay":22,"everyDays":1}]}""")
        store.replaceReminders("alice", listOf(reminder("ranges").copy(rule = rule)))
        store.close()
        store = LocalStore(RuntimeEnvironment.getApplication())
        val loaded = checkNotNull(store.reminder("alice", "ranges"))
        val after = java.time.Instant.parse("2026-01-09T08:00:00Z").toEpochMilli()
        val dates = com.qcbru.remind.data.Schedule.preview(loaded.rule, after, 3)
        assertEquals(listOf("09", "10", "11").map { java.time.Instant.parse("2026-01-${it}T09:00:00Z").toEpochMilli() }, dates)
    }

    @Test fun queuedSaveSurvivesProcessRestartAndServerSnapshots() {
        val pending = reminder("queued").copy(version = 0, priority = true)
        store.queueSave("alice", pending, 100L)
        store.close()
        store = LocalStore(RuntimeEnvironment.getApplication())
        store.replaceReminders("alice", emptyList())
        assertEquals(listOf(LocalStore.PendingSave("queued", 100L, true)), store.pendingSaves("alice"))
        assertTrue(store.pendingSaves("bob").isEmpty())
        val server = pending.copy(version = 1, nextDueAt = 200L)
        store.replaceReminders("alice", listOf(server))
        assertEquals(0L, store.reminder("alice", "queued")?.version)
        store.finishSave("alice", "queued")
        store.replaceReminders("alice", listOf(server))
        assertEquals(200L, store.reminder("alice", "queued")?.nextDueAt)
    }

    @Test fun mirrorsAccountsSeparately() {
        store.replaceReminders("alice", listOf(reminder("a"), reminder("b")))
        store.replaceReminders("bob", listOf(reminder("b")))
        store.replaceReminders("alice", listOf(reminder("a")))
        assertEquals(listOf("a"), store.reminders("alice").map { it.id })
        assertEquals(listOf("b"), store.reminders("bob").map { it.id })
        store.clearAccount("alice")
        assertTrue(store.reminders("alice").isEmpty())
        assertEquals(1, store.reminders("bob").size)
    }

    @Test fun preservesSharedIdentityAndPersonalPriorityAcrossRestart() {
        val shared = reminder("shared").copy(sharedId = "shared", sharedVersion = 3L,
            participantNames = listOf("Alice", "Bob"), priority = false, priorityOverride = false)
        store.saveReminder("alice", shared)
        store.saveReminder("bob", shared.copy(priority = true, priorityOverride = null))
        store.close()
        store = LocalStore(RuntimeEnvironment.getApplication())
        assertEquals(3L, store.reminder("alice", "shared")?.sharedVersion)
        assertEquals(listOf("Alice", "Bob"), store.reminder("alice", "shared")?.participantNames)
        assertEquals(false, store.reminder("alice", "shared")?.priorityOverride)
        assertEquals(true, store.reminder("bob", "shared")?.priority)
        assertNull(store.reminder("bob", "shared")?.priorityOverride)
    }

    @Test fun deduplicatesTheSameAlertButKeepsLaterNudges() {
        assertTrue(store.claimAlert("alice", "r1_100", "r1_1", 100, "local", 120_000))
        assertFalse(store.claimAlert("alice", "r1_100", "r1_1", 101, "push", 120_000))
        assertTrue(store.isLocalAlert("alice", "r1_100"))
        assertEquals(listOf("r1_100"), store.alertIds("alice", "r1_1"))
        assertFalse(store.claimAlert("alice", "r1_200", "r1_1", 60_000, "push", 120_000))
        assertTrue(store.claimAlert("alice", "r1_200", "r1_1", 300_000, "push", 120_000))
        assertFalse(store.isLocalAlert("alice", "r1_200"))
        assertTrue(store.claimAlert("bob", "r1_100", "r1_1", 100, "push", Long.MAX_VALUE))
        assertFalse(store.claimAlert("bob", "r1_300", "r1_1", 600_000, "push", Long.MAX_VALUE))
    }

    @Test fun queuesActionsAndPreservesLocalOverlayUntilSync() {
        val original = reminder("r1")
        store.replaceReminders("alice", listOf(original))
        val action = PendingAction("r1_1_done", "alice", "r1", "r1_1", "done", null, null, true)
        store.queue(action); store.queue(action)
        assertTrue(store.hasPendingAction("alice", "r1_1"))
        val local = original.copy(title = "Local title")
        store.saveReminder("alice", local)
        store.replaceReminders("alice", listOf(original))
        assertEquals("Local title", store.reminder("alice", "r1")?.title)
        assertEquals(listOf(action), store.pending("alice"))
        store.removeAction(action.requestId)
        assertFalse(store.hasPendingAction("alice", "r1_1"))
        store.replaceReminders("alice", listOf(original))
        assertEquals("r1", store.reminder("alice", "r1")?.title)
    }

    @Test fun tracksTheLatestPostedOccurrencePerAccountAndReminder() {
        val first = com.qcbru.remind.data.PostedNotification("r1_100", 130, "r1_130")
        val next = com.qcbru.remind.data.PostedNotification("r1_200", 200, "r1_200")
        store.savePostedNotification("alice", "r1", first)
        store.savePostedNotification("bob", "r1", first)
        store.savePostedNotification("alice", "r1", next)
        assertEquals(next, store.postedNotification("alice", "r1"))
        assertEquals(first, store.postedNotification("bob", "r1"))
        store.clearAccount("alice")
        assertNull(store.postedNotification("alice", "r1"))
        assertEquals(first, store.postedNotification("bob", "r1"))
    }

    @Test fun upgradesQueuedActionsWithoutLosingThem() {
        val context = RuntimeEnvironment.getApplication()
        store.close()
        context.deleteDatabase("remind.db")
        context.openOrCreateDatabase("remind.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE actions(request_id TEXT PRIMARY KEY, uid TEXT NOT NULL, reminder_id TEXT NOT NULL, occurrence_id TEXT NOT NULL, action TEXT NOT NULL, snooze_minutes INTEGER, local_delivery INTEGER NOT NULL)")
            db.execSQL("INSERT INTO actions VALUES('old','alice','r1','r1_1','snooze',10,1)")
            db.version = 1
        }
        store = LocalStore(context)
        assertEquals(listOf(PendingAction("old", "alice", "r1", "r1_1", "snooze", 10, null, true)),
            store.pending("alice"))
        assertTrue(store.postedNotifications("alice").isEmpty())
    }
}
