package com.qcbru.remind

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.qcbru.remind.data.Proposal
import com.qcbru.remind.data.ProposalReview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReminderReviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unsentCorrectionBlocksSubmission() {
        var saves = 0
        compose.setContent { MaterialTheme {
            ReminderSubmission("create", false, false, false, true, { saves++ })
        } }
        compose.onNodeWithText("Create reminder").assertIsNotEnabled()
        compose.onNodeWithText("Send or clear your changes first.").assertExists()
        assertEquals(0, saves)
    }

    @Test fun savingLocksSubmissionAndPriority() {
        var changes = 0
        val proposal = Proposal("p", "create", "Water plants", emptyList(), null, null,
            review = ProposalReview("Water plants", null, null, null, emptyList(), null))
        compose.setContent { MaterialTheme {
            androidx.compose.foundation.layout.Column {
                ReminderReview(proposal, true, onPriority = { changes++ })
                ReminderSubmission("create", false, true, true, false, {})
            }
        } }
        compose.onNodeWithText("Saving…").assertIsNotEnabled()
        compose.onNodeWithText("Priority alarm").assertIsNotEnabled()
        assertEquals(0, changes)
    }

    @Test fun savedReceiptDoesNotInventNextAlert() {
        var opened = false
        compose.setContent { MaterialTheme { SavedReminderCard("Water plants", null, false, onView = { opened = true }) } }
        compose.onNodeWithText("Updating schedule…").assertExists()
        compose.onNodeWithText("View reminder").performClick()
        assertEquals(true, opened)
    }

    @Test fun destructiveSharedActionIsExplicit() {
        compose.setContent { MaterialTheme {
            ReminderSubmission("delete", true, false, false, false, {})
        } }
        compose.onNodeWithText("Delete for everyone").assertIsEnabled()
    }
}
