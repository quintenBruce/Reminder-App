package com.qcbru.remind

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun AlertPermissionDialog(flow: PermissionFlow, onContinue: () -> Unit, onCancel: () -> Unit) {
    val save = flow.operation.kind in listOf(PermissionOperationKind.CONFIRM, PermissionOperationKind.PRIORITY)
    AlertDialog(onDismissRequest = onCancel,
        title = { Text(flow.capability.title) },
        text = { Text(if (flow.denied)
            "Access was not granted. ${flow.capability.explanation}${if (save) " Your reminder has not been saved." else ""}"
            else flow.capability.explanation) },
        confirmButton = { TextButton(onClick = onContinue) { Text(if (flow.denied) "Try again" else "Continue") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Not now") } })
}
