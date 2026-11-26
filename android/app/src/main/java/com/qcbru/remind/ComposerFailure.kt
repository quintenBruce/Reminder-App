package com.qcbru.remind

import com.google.firebase.functions.FirebaseFunctionsException
import com.qcbru.remind.data.Proposal
import com.qcbru.remind.data.Reminder

internal fun requestMatches(request: Long, activeRequest: Long, uid: String?, activeUid: String?,
    scope: String, activeScope: String?): Boolean =
    request == activeRequest && uid != null && uid == activeUid && scope == activeScope

internal fun proposalNeedsUpdate(proposal: Proposal, rejected: Boolean, attemptedId: String?, now: Long): Boolean =
    rejected || (attemptedId != proposal.id && proposal.expiresAt?.let { it <= now } == true)

internal fun receiptReminder(receipt: SavedReminderReceipt, reminders: List<Reminder>): Reminder? =
    reminders.find { it.id == receipt.reminderId &&
        (receipt.committedAt == null || it.updatedAt >= receipt.committedAt) }

internal data class ComposerFailure(val message: String, val needsReview: Boolean = false)

internal fun composerFailure(error: Exception): ComposerFailure {
    val callable = error as? FirebaseFunctionsException
    val reason = (callable?.details as? Map<*, *>)?.get("reason") as? String
    return classifyComposerFailure(reason, callable?.code?.name, error.message.orEmpty())
}

internal fun classifyComposerFailure(reason: String?, code: String?, message: String): ComposerFailure {
    val detail = message.lowercase()
    return when {
        reason == "proposal_expired" || "proposal expired" in detail ->
            ComposerFailure("This review expired. Ask for an updated review.", true)
        reason == "reminder_changed" || "reminder changed" in detail ->
            ComposerFailure("This reminder changed elsewhere. Ask for an updated review.", true)
        reason == "schedule_passed" || "proposed time has passed" in detail ->
            ComposerFailure("The proposed time has passed. Ask for a new time.", true)
        reason == "conversation_abandoned" || "conversation was abandoned" in detail ->
            ComposerFailure("This draft is no longer available. Start a new reminder.", true)
        code == "RESOURCE_EXHAUSTED" -> ComposerFailure("A usage limit was reached. Try again later; your request is kept here.")
        code in listOf("UNAVAILABLE", "DEADLINE_EXCEEDED") || errorLooksOffline(detail) ->
            ComposerFailure("Could not reach Remind. Check your connection and retry.")
        else -> ComposerFailure(message.ifBlank { "Could not complete the request. Please retry." })
    }
}

private fun errorLooksOffline(message: String) = listOf("network", "offline", "unable to resolve host").any { it in message }
