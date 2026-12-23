package com.packablock.keyturn.ui.pairing

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.packablock.keyturn.BuildConfig
import com.packablock.keyturn.ui.theme.ZuneHairline
import com.packablock.keyturn.ui.theme.ZuneInkPrimary
import com.packablock.keyturn.ui.theme.ZuneMagenta
import com.packablock.keyturn.ui.theme.ZuneSurface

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
        shape = RoundedCornerShape(2.dp),
        containerColor = ZuneSurface,
        titleContentColor = ZuneInkPrimary,
        title = {
            Text(
                text = "Add account or server",
                fontSize = 22.sp,
                fontWeight = FontWeight.Light,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onLaunchQrScanner()
                    },
                    shape = RoundedCornerShape(0.dp),
                    border = BorderStroke(1.dp, ZuneHairline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkPrimary),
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
                        shape = RoundedCornerShape(0.dp),
                        border = BorderStroke(1.dp, ZuneMagenta),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkPrimary),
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
                    shape = RoundedCornerShape(0.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = issuer,
                    onValueChange = { issuer = it },
                    label = { Text("Service name (manual setup)") },
                    singleLine = true,
                    shape = RoundedCornerShape(0.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Account label") },
                    singleLine = true,
                    shape = RoundedCornerShape(0.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text("Base32 setup key") },
                    singleLine = true,
                    shape = RoundedCornerShape(0.dp),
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
                Text("Add", color = ZuneMagenta)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
