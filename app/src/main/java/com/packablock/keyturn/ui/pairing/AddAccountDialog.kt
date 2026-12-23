package com.packablock.keyturn.ui.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.packablock.keyturn.BuildConfig

@Composable
fun AddAccountDialog(
    onDismiss: () -> Unit,
    onLaunchQrScanner: () -> Unit,
    onSubmitUriOrJson: (String) -> Unit,
    onSubmitManual: (issuer: String, label: String, secret: String) -> Unit,
) {
    var pastePayload by remember { mutableStateOf("") }
    var issuer by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add account or server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onLaunchQrScanner()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Scan QR code with camera")
                }

                if (BuildConfig.DEBUG) {
                    OutlinedButton(
                        onClick = {
                            val targetUrl = if (pastePayload.startsWith("http")) {
                                pastePayload
                            } else {
                                "http://100.114.84.122:8080"
                            }
                            onSubmitUriOrJson(targetUrl)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Connect local Keyturn server")
                    }
                }

                OutlinedTextField(
                    value = pastePayload,
                    onValueChange = { pastePayload = it },
                    label = { Text("Paste otpauth://, keyturn://, or pairing JSON") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = issuer,
                    onValueChange = { issuer = it },
                    label = { Text("Service name (manual setup)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Account label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text("Base32 setup key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (pastePayload.isNotBlank()) {
                        onSubmitUriOrJson(pastePayload)
                        onDismiss()
                    } else if (secret.isNotBlank()) {
                        onSubmitManual(issuer, label, secret)
                        onDismiss()
                    }
                },
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
