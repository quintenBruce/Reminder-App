package com.qcbru.remind.data

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val timestamp = DateTimeFormatter.ofPattern("MMM d, uuuu · h:mm a z", Locale.US)
private val snoozeClock = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

internal fun dateLabel(value: Long?, zone: ZoneId = ZoneId.systemDefault()): String =
    value?.let { timestamp.withZone(zone).format(Instant.ofEpochMilli(it)) } ?: "—"

internal data class ReminderGroup(val label: String, val reminders: List<Reminder>)

internal fun groupUpcomingReminders(
    reminders: List<Reminder>,
    now: ZonedDateTime = ZonedDateTime.now(),
): List<ReminderGroup> {
    val today = now.toLocalDate()
    val grouped = reminders.filter { it.active }.groupBy { reminder ->
        val day = reminder.nextDueAt?.let { Instant.ofEpochMilli(it).atZone(now.zone).toLocalDate() }
        when {
            reminder.currentAlert || (reminder.nextDueAt ?: Long.MAX_VALUE) < now.toInstant().toEpochMilli() -> "Needs attention"
            day == today -> "Today"
            day == today.plusDays(1) -> "Tomorrow"
            else -> "Later"
        }
    }
    return listOf("Needs attention", "Today", "Tomorrow", "Later").mapNotNull { label ->
        grouped[label]?.let { ReminderGroup(label, it.sortedWith(compareBy<Reminder> { reminder ->
            reminder.nextDueAt ?: Long.MAX_VALUE
        }.thenBy { reminder -> reminder.id })) }
    }
}

/** A recurrence stays tied to its original wall clock even when the device travels. */
internal fun recurrenceScheduleLabel(review: ProposalReview, deviceZone: ZoneId = ZoneId.systemDefault()): String? =
    recurrenceScheduleLabel(review.scheduleZone, review.scheduleHour, review.scheduleMinute, deviceZone)

internal fun recurrenceScheduleLabel(rule: org.json.JSONObject, deviceZone: ZoneId = ZoneId.systemDefault()): String? {
    if (rule.optString("kind") in listOf("once", "interval")) return null
    return recurrenceScheduleLabel(rule.optString("timeZone").takeIf { it.isNotBlank() },
        rule.intOrNull("hour"), rule.intOrNull("minute"), deviceZone)
}

private fun recurrenceScheduleLabel(zone: String?, hour: Int?, minute: Int?, deviceZone: ZoneId): String? {
    if (zone.isNullOrBlank() || zone == deviceZone.id) return null
    if (runCatching { ZoneId.of(zone) }.isFailure) return null
    val clock = if (hour != null && hour in 0..23 && minute != null && minute in 0..59)
        " at ${java.time.LocalTime.of(hour, minute).format(snoozeClock)}" else ""
    return "Schedule follows $zone$clock. Alert times are shown in ${deviceZone.id}."
}

internal data class CalendarSnoozeOption(val label: String, val at: Long)

internal fun calendarSnoozeOptions(now: ZonedDateTime): List<CalendarSnoozeOption> {
    val today = now.toLocalDate()
    return listOf(
        "This afternoon" to today.atTime(13, 0),
        "This evening" to today.atTime(18, 0),
        "Tomorrow" to today.plusDays(1).atTime(9, 0),
    ).mapNotNull { (label, time) ->
        val target = time.atZone(now.zone)
        if (target.isAfter(now)) {
            CalendarSnoozeOption("$label (${snoozeClock.format(target)})", target.toInstant().toEpochMilli())
        } else null
    }
}
