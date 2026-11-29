package com.qcbru.remind

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.Test

class FriendNameDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun failedSaveRetainsDraftAndReopeningShowsSavedNickname() {
        val open = mutableStateOf(true)
        var saved = "Bobby"
        var attempts = 0
        compose.setContent {
            MaterialTheme {
                if (open.value) {
                    FriendNameDialog("Edit nickname", "Nickname", saved, false,
                        onDismiss = { open.value = false },
                        onSave = { value, onError ->
                            if (++attempts == 1) onError("Could not save. Try again.")
                            else {
                                saved = value
                                open.value = false
                            }
                        },
                        hint = "Only you can see this nickname.",
                    )
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("Rob")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Could not save. Try again.").assertExists()
        compose.onNodeWithText("Rob").assertExists()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Edit nickname").assertDoesNotExist()
        compose.runOnIdle { open.value = true }
        compose.onNodeWithText("Rob").assertExists()
    }
}
