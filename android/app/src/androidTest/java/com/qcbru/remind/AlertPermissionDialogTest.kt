package com.qcbru.remind

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AlertPermissionDialogTest {
    @get:Rule val compose = createComposeRule()
    private val operation = PermissionOperation(PermissionOperationKind.CONFIRM, "a", true, "p", "c")

    @Test fun exactAccessIsExplainedBeforeOpeningSettings() {
        var continued = 0
        compose.setContent { MaterialTheme {
            AlertPermissionDialog(PermissionFlow(operation, AlertCapability.EXACT_ALARMS), { continued++ }, {})
        } }
        compose.onNodeWithText("Allow alarms and reminders").assertExists()
        compose.onNodeWithText("Priority reminders need exact-alarm access to ring on time.").assertExists()
        assertEquals(0, continued)
        compose.onNodeWithText("Continue").performClick()
        assertEquals(1, continued)
    }

    @Test fun denialOffersRecoveryWithoutSaving() {
        var retried = 0
        var canceled = 0
        compose.setContent { MaterialTheme {
            AlertPermissionDialog(PermissionFlow(operation, AlertCapability.FULLSCREEN, denied = true), { retried++ }, { canceled++ })
        } }
        compose.onNodeWithText("Your reminder has not been saved.", substring = true).assertExists()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retried)
        compose.onNodeWithText("Not now").performClick()
        assertEquals(1, canceled)
    }
}
