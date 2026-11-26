package com.qcbru.remind

import com.qcbru.remind.data.Proposal
import com.qcbru.remind.data.Reminder
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ComposerRecoveryTest {
    private val proposal = Proposal("p1", "create", "Water plants", emptyList(), null, null, expiresAt = 100L)

    @Test fun expiredDraftRequiresReviewButUnknownSaveCanRetrySameId() {
        assertTrue(proposalNeedsUpdate(proposal, false, null, 100L))
        assertFalse(proposalNeedsUpdate(proposal, false, "p1", 200L))
        assertTrue(proposalNeedsUpdate(proposal, true, "p1", 200L))
        assertTrue(proposalNeedsUpdate(proposal.copy(id = "p2"), false, "p1", 200L))
        assertFalse(proposalNeedsUpdate(proposal.copy(expiresAt = null), false, null, 200L))
    }

    @Test fun saveReceiptWaitsForCommittedSchedule() {
        val reminder = Reminder("r", "Plants", "", JSONObject(), "active", 1000L,
            null, null, null, null, null, 1L, 100L)
        val receipt = SavedReminderReceipt("r", "Plants", 200L)
        assertNull(receiptReminder(receipt, listOf(reminder)))
        assertNull(receiptReminder(receipt, listOf(reminder.copy(id = "other", updatedAt = 200L))))
        assertEquals(2000L, receiptReminder(receipt, listOf(reminder.copy(updatedAt = 200L, nextDueAt = 2000L)))?.nextDueAt)
    }

    @Test fun lateResponsesCannotReplaceNewConversationOrHistorySession() {
        assertTrue(requestMatches(1, 1, "a", "a", "session1", "session1"))
        assertFalse(requestMatches(1, 2, "a", "a", "session1", "session1"))
        assertFalse(requestMatches(1, 1, "a", "b", "session1", "session1"))
        assertFalse(requestMatches(1, 1, "a", "a", "session1", "session2"))
        assertFalse(requestMatches(1, 1, "a", null, "session1", "session1"))
    }

    @Test fun failureReasonsPreserveRecoveryChoicesAndLegacyMessages() {
        assertTrue(classifyComposerFailure("proposal_expired", null, "").needsReview)
        assertTrue(classifyComposerFailure(null, "FAILED_PRECONDITION", "Shared reminder changed. Ask again.").needsReview)
        assertTrue(classifyComposerFailure("schedule_passed", null, "").needsReview)
        assertFalse(classifyComposerFailure(null, "UNAVAILABLE", "").needsReview)
        assertTrue(classifyComposerFailure(null, "RESOURCE_EXHAUSTED", "").message.contains("usage limit"))
    }
}
