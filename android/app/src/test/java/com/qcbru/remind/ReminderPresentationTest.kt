package com.qcbru.remind

import com.qcbru.remind.data.Proposal
import com.qcbru.remind.data.Reminder
import com.qcbru.remind.data.groupUpcomingReminders
import com.qcbru.remind.data.recurrenceScheduleLabel
import com.qcbru.remind.data.calendarSnoozeOptions
import com.qcbru.remind.data.dateLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.json.JSONObject

class ReminderPresentationTest {
    @Test fun monthlyActionsUseOriginalOccurrenceAndPredictMatchingLocalSchedule() {
        fun time(value: String) = Instant.parse(value).toEpochMilli()
        val at = time("2026-12-12T14:00:00Z")
        val rule = JSONObject("""{"kind":"monthly_ranges","timeZone":"America/Chicago","startAt":"2026-12-01T08:00:00-06:00",
            "hour":8,"minute":0,"ranges":[{"startDay":1,"endDay":10,"everyDays":2},{"startDay":10,"endDay":22,"everyDays":1}]}""")
        val reminder = Reminder("r", "Books", "", rule, "active", at + 1_800_000, at, at, at, null, null, 1, at)
        val actions = com.qcbru.remind.data.reminderActions(reminder, at, at).associateBy { it.id }
        assertEquals("Skip today", actions.getValue("skip").label)
        assertEquals("Done for December", actions.getValue("done_month").label)
        for (id in listOf("skip", "done", "done_month")) {
            val updated = com.qcbru.remind.data.LocalActions.apply(reminder, "r_$at", id, at)
            assertEquals(actions.getValue(id).next, updated.nextDueAt)
        }
        assertEquals(time("2026-12-13T14:00:00Z"), actions.getValue("skip").next)
        assertEquals(time("2027-01-01T14:00:00Z"), actions.getValue("done_month").next)
        assertEquals("Done for December", com.qcbru.remind.data.reminderActions(reminder, at, time("2027-01-01T13:00:00Z")).first().label)
    }

    @Test fun snoozeOptionsExpireAtTheirLocalTimes() {
        fun labels(time: String) = calendarSnoozeOptions(ZonedDateTime.parse(time)).map { it.label }

        assertEquals(listOf("This afternoon (1:00 PM)", "This evening (6:00 PM)", "Tomorrow (9:00 AM)"),
            labels("2026-11-22T12:59:59-06:00[America/Chicago]"))
        assertEquals(listOf("This evening (6:00 PM)", "Tomorrow (9:00 AM)"),
            labels("2026-11-22T13:00:00-06:00[America/Chicago]"))
        assertEquals(listOf("Tomorrow (9:00 AM)"),
            labels("2026-11-22T18:00:00-06:00[America/Chicago]"))
    }

    @Test fun snoozeOptionsUseWallClockTimesAcrossDaylightSaving() {
        val beforeChange = ZonedDateTime.parse("2026-03-07T18:00:00-06:00[America/Chicago]")
        assertEquals(Instant.parse("2026-03-08T14:00:00Z").toEpochMilli(),
            calendarSnoozeOptions(beforeChange).single().at)

        val afterMidnight = ZonedDateTime.parse("2026-03-08T00:05:00-06:00[America/Chicago]")
        assertEquals(Instant.parse("2026-03-08T18:00:00Z").toEpochMilli(),
            calendarSnoozeOptions(afterMidnight).first().at)
    }

    @Test fun timestampsUseRequestedZoneAndItsDaylightSavingRules() {
        val zone = ZoneId.of("America/Los_Angeles")
        assertEquals("Jul 2, 2026 · 11:00 AM PDT", dateLabel(Instant.parse("2026-07-02T18:00:00Z").toEpochMilli(), zone))
        assertEquals("Jan 1, 2026 · 5:30 PM PST", dateLabel(Instant.parse("2026-01-02T01:30:00Z").toEpochMilli(), zone))
    }

    @Test fun changingDeviceZoneChangesLabelsWithoutRestarting() {
        val previous = TimeZone.getDefault()
        try {
            val at = Instant.parse("2026-01-02T01:30:00Z").toEpochMilli()
            TimeZone.setDefault(TimeZone.getTimeZone("America/Chicago"))
            assertEquals("Jan 1, 2026 · 7:30 PM CST", dateLabel(at))
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            assertEquals("Jan 2, 2026 · 10:30 AM JST", dateLabel(at))
        } finally { TimeZone.setDefault(previous) }
    }

    @Test fun upcomingGroupsUseDeviceCalendarDaysAndStableTieOrdering() {
        val now = ZonedDateTime.parse("2026-03-07T23:30:00-08:00[America/Los_Angeles]")
        fun reminder(id: String, at: String) = Reminder(id, id, "", JSONObject(), "active",
            Instant.parse(at).toEpochMilli(), null, null, null, null, null, 1, 1)
        val reminders = listOf(reminder("z", "2026-03-08T07:45:00Z"), reminder("a", "2026-03-08T07:45:00Z"),
            reminder("tomorrow", "2026-03-09T06:30:00Z"), reminder("later", "2026-03-09T08:00:00Z"),
            reminder("overdue", "2026-03-08T07:00:00Z"),
            reminder("inactive", "2026-03-08T07:45:00Z").copy(status = "completed"),
            reminder("alert", "2026-03-09T08:00:00Z").copy(lastScheduledAt = 1, lastSentAt = 2))
        val groups = groupUpcomingReminders(reminders, now)
        assertEquals(listOf("Needs attention", "Today", "Tomorrow", "Later"), groups.map { it.label })
        assertEquals(listOf("overdue", "alert"), groups[0].reminders.map { it.id })
        assertEquals(listOf("a", "z"), groups[1].reminders.map { it.id })
        assertEquals(listOf("tomorrow"), groups[2].reminders.map { it.id })
        assertEquals(listOf("later"), groups[3].reminders.map { it.id })
    }

    @Test fun foreignRecurrenceRetainsOriginalZoneAndClock() {
        val proposal = Proposal.fromMap(mapOf("id" to "p", "action" to "create", "title" to "Call",
            "readback" to "Call", "rule" to mapOf("kind" to "daily", "timeZone" to "America/New_York", "hour" to 9, "minute" to 30)))
        assertEquals("America/New_York", proposal.review?.scheduleZone)
        assertEquals(9, proposal.review?.scheduleHour)
        assertEquals("Schedule follows America/New_York at 9:30 AM. Alert times are shown in America/Los_Angeles.",
            recurrenceScheduleLabel(proposal.review!!, ZoneId.of("America/Los_Angeles")))
        assertNull(recurrenceScheduleLabel(proposal.review!!, ZoneId.of("America/New_York")))
    }

    @Test fun proposalReadsStructuredReviewAndStillAcceptsOlderResponses() {
        val base = mapOf("id" to "p", "action" to "create", "readback" to "Legacy reply", "title" to "Team check-in")
        val legacy = Proposal.fromMap(base + ("rule" to mapOf("kind" to "daily")))
        assertEquals("Daily", legacy.review?.recurrence)
        assertNull(legacy.review?.actionDetail)
        val proposal = Proposal.fromMap(base + ("review" to mapOf(
            "title" to "Team check-in", "recipients" to listOf("Sam", "Lee"), "endsAt" to 42,
        )))
        assertEquals(listOf("Sam", "Lee"), proposal.review?.recipients)
        assertEquals(42L, proposal.review?.endsAt)
    }
}
