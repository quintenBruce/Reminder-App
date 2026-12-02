package com.qcbru.remind.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ReminderAction(val id: String, val label: String, val next: Long? = null)

private val monthLabel = DateTimeFormatter.ofPattern("MMMM", Locale.US)
private val dayLabel = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val monthlyKinds = setOf("monthly_ranges", "monthly_range", "monthly_weekly")

internal fun completionBoundary(reminder: Reminder, action: String, at: Long): Long? {
    val rule = reminder.rule
    val zone = runCatching { ZoneId.of(rule.getString("timeZone")) }.getOrNull() ?: return null
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val kind = rule.optString("kind")
    val end = when {
        action == "done_month" && kind in monthlyKinds -> day.withDayOfMonth(1).plusMonths(1)
        action == "done_week" && kind == "weekly" -> day.plusDays(8L - day.dayOfWeek.value)
        action == "done_window" && kind == "monthly_ranges" && reminder.completionPreference == "window" -> {
            val values = rule.optJSONArray("ranges") ?: return null
            val ranges = (0 until values.length()).map {
                val range = values.getJSONObject(it)
                range.getInt("startDay")..range.getInt("endDay")
            }.sortedBy { it.first }
            if (ranges.zipWithNext().any { (a, b) -> a.last >= b.first }) return null
            val range = ranges.firstOrNull { day.dayOfMonth in it } ?: return null
            day.withDayOfMonth(minOf(day.lengthOfMonth(), range.last)).plusDays(1)
        }
        else -> return null
    }
    return end.atStartOfDay(zone).toInstant().toEpochMilli()
}

internal fun reminderActions(reminder: Reminder, at: Long, now: Long = System.currentTimeMillis()): List<ReminderAction> {
    val zone = runCatching { ZoneId.of(reminder.rule.getString("timeZone")) }.getOrDefault(ZoneId.systemDefault())
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val kind = reminder.rule.optString("kind")
    val next = Schedule.next(reminder.rule, maxOf(at, now))
    val anotherToday = Schedule.next(reminder.rule, at)?.let {
        Instant.ofEpochMilli(it).atZone(zone).toLocalDate() == day
    } == true || kind == "interval"
    val done = ReminderAction("done", if (!anotherToday && kind != "once") {
        if (day == today) "Done for today" else "Done for ${dayLabel.format(day)}"
    } else "Done", next)
    val skip = ReminderAction("skip", when {
        anotherToday -> "Skip this check"
        day == today -> "Skip today"
        else -> "Skip ${dayLabel.format(day)}"
    }, next)
    val scope = when (reminder.completionPreference) {
        "week" -> "done_week"
        "window" -> if (completionBoundary(reminder, "done_window", at) != null) "done_window" else "done_month"
        else -> "done_month"
    }
    val period = completionBoundary(reminder, scope, at)?.let { boundary ->
        val label = when (scope) {
            "done_week" -> "Done for week of ${dayLabel.format(day.minusDays((day.dayOfWeek.value - 1).toLong()))}"
            "done_window" -> "Done for this range"
            else -> "Done for ${monthLabel.format(day)}"
        }
        ReminderAction(scope, label, Schedule.next(reminder.rule, maxOf(boundary - 1, now)))
    }
    val acknowledgments = when {
        kind == "once" -> listOf(done)
        period == null -> listOf(done, skip)
        reminder.completionPreference == "occurrence" -> listOf(done, skip, period)
        else -> listOf(period, skip, done)
    }
    return acknowledgments + ReminderAction("snooze", "Remind me later")
}
