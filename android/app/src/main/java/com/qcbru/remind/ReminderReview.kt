package com.qcbru.remind

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.qcbru.remind.data.Proposal
import com.qcbru.remind.data.dateLabel
import com.qcbru.remind.data.recurrenceScheduleLabel

internal fun proposalActionLabel(action: String, shared: Boolean = false): String = when (action) {
    "create" -> "Create reminder"
    "edit" -> "Save changes"
    "delete" -> if (shared) "Delete for everyone" else "Delete reminder"
    "cancel" -> "Cancel reminder"
    "done" -> "Mark done"
    "dismiss" -> "Dismiss reminder"
    "snooze" -> "Snooze reminder"
    else -> "Confirm action"
}

@Composable
internal fun DiscardDraftDialog(busy: Boolean, onDiscard: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(onDismissRequest = onKeep, title = { Text("Discard this draft?") },
        text = { Text("Your conversation and unsent changes will be cleared.") },
        confirmButton = { TextButton(enabled = !busy, onClick = onDiscard) { Text("Discard draft") } },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep editing") } })
}

@Composable
internal fun ReminderReview(proposal: Proposal, busy: Boolean, onPriority: (Boolean) -> Unit, timeZoneRevision: Int = 0) {
    var expanded by rememberSaveable(proposal.id) { mutableStateOf(false) }
    val review = proposal.review
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (proposal.action == "delete") "REVIEW DELETION" else "REVIEW REMINDER",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            if (review == null) Text(proposal.readback, style = MaterialTheme.typography.bodyLarge)
            else {
                review.title?.let { Text(it, style = MaterialTheme.typography.headlineSmall) }
                review.actionDetail?.let { Text(it) }
                (review.whenAt ?: proposal.preview.firstOrNull())?.let {
                    Text("Next alert · ${dateLabel(it)}", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
                review.recurrence?.takeUnless { it == "Once" }?.let { Text("Repeats · $it${review.repeatTime?.let { time -> " at $time" }.orEmpty()}") }
                recurrenceScheduleLabel(review)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (review.recipients.isNotEmpty()) Text("Shared with · ${review.recipients.joinToString()}")
                review.followUpMinutes?.let { Text("Follow-up · Every $it minutes until Done") }
                review.notes?.takeIf { it.isNotBlank() }?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (proposal.preview.size > 1 || review?.startsAt != null || review?.endsAt != null || !review?.recipients.isNullOrEmpty()) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Fewer details" else "More details") }
                if (expanded) {
                    proposal.preview.drop(1).take(2).forEach { Text("Later · ${dateLabel(it)}", style = MaterialTheme.typography.bodyMedium) }
                    review?.startsAt?.let { Text("Starts · ${dateLabel(it)}") }
                    review?.endsAt?.let { Text("Ends · ${dateLabel(it)}") }
                    if (!review?.recipients.isNullOrEmpty()) Text("Participants can edit. Done and snooze affect only you.", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (proposal.action in listOf("create", "edit")) {
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().toggleable(value = proposal.priority, enabled = !busy,
                    role = Role.Switch, onValueChange = onPriority), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text("Priority alarm", style = MaterialTheme.typography.titleSmall)
                        Text("Fullscreen when permitted", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = proposal.priority, onCheckedChange = null, enabled = !busy)
                }
                if (proposal.priority) {
                    if (!review?.recipients.isNullOrEmpty()) Text("Shared default; each person can override it.", style = MaterialTheme.typography.bodySmall)
                    PriorityAccessButton()
                }
            }
        }
    }
}

@Composable
internal fun ReminderSubmission(action: String, shared: Boolean, busy: Boolean, saving: Boolean,
    hasUnsentChanges: Boolean, needsUpdate: Boolean, onConfirm: () -> Unit, onDiscard: () -> Unit,
    onUpdate: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (needsUpdate) {
            Text("This review needs updating before it can be saved.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
            TextButton(enabled = !busy, onClick = onUpdate) { Text("Ask for an updated review") }
        } else if (hasUnsentChanges) Text("Send or clear your changes first.", style = MaterialTheme.typography.bodySmall)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth(), enabled = !busy && !hasUnsentChanges && !needsUpdate,
                colors = if (action == "delete") ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    else ButtonDefaults.buttonColors()) {
                if (saving) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                Text(if (saving) "Saving…" else proposalActionLabel(action, shared))
            }
            TextButton(enabled = !busy, onClick = onDiscard) { Text("Discard draft") }
        }
    }
}

@Composable
internal fun SavedReminderCard(title: String, nextDueAt: Long?, synchronized: Boolean, onView: () -> Unit, timeZoneRevision: Int = 0) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Reminder saved", style = MaterialTheme.typography.labelLarge)
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(if (!synchronized) "Updating schedule…" else nextDueAt?.let { "Next alert · ${dateLabel(it)}" } ?: "No upcoming alert")
            TextButton(onClick = onView) { Text("View reminder") }
        }
    }
}
