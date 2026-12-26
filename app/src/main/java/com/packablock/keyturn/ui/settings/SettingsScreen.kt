package com.packablock.keyturn.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.packablock.keyturn.core.security.DeviceIdentity
import com.packablock.keyturn.data.LedgerTransportKind
import com.packablock.keyturn.data.OtpAccount
import com.packablock.keyturn.data.OtpAccountKind
import com.packablock.keyturn.data.PairedLedger
import com.packablock.keyturn.ui.theme.ZuneDenyRed
import com.packablock.keyturn.ui.theme.ZuneHairline
import com.packablock.keyturn.ui.theme.ZuneInkMuted
import com.packablock.keyturn.ui.theme.ZuneInkPrimary
import com.packablock.keyturn.ui.theme.ZuneOrange

private data class SettingsRuleItem(
    val id: String,
    val title: String,
    val subtitle: String,
)

private val settingsRuleItems = listOf(
    SettingsRuleItem(
        id = "notify-agent-birth",
        title = "New agent created",
        subtitle = "Alert when an agent_birth entry joins the audit log",
    ),
    SettingsRuleItem(
        id = "notify-acl-widened",
        title = "Permissions updated",
        subtitle = "High-priority alert when acl_updated changes access",
    ),
    SettingsRuleItem(
        id = "notify-multikey-commit",
        title = "Timed lock completed",
        subtitle = "Quiet digest when a multi-key unlock commits",
    ),
)

@Composable
fun SettingsScreen(
    identity: DeviceIdentity?,
    accounts: List<OtpAccount>,
    ledgers: List<PairedLedger>,
    enabledRuleIds: Set<String>,
    needsNotificationPermission: Boolean,
    onDeleteAccount: (String) -> Unit,
    onDeleteLedger: (String) -> Unit,
    onToggleRule: (String) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onCopyIdentity: (String) -> Unit,
    onClearIgnoredCooldowns: () -> Unit,
    onResetAllData: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showResetConfirm by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
    ) {
        // Section 1: Paired Verification Codes
        item {
            SectionHeader(
                title = "Paired verification codes",
                subtitle = "${accounts.size} enrolled",
            )
        }
        if (accounts.isEmpty()) {
            item {
                EmptyRow("No verification codes enrolled.")
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }
        } else {
            items(accounts, key = { "acct:${it.id}" }) { account ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = account.issuer,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Normal,
                            color = ZuneInkPrimary,
                        )
                        val kindLabel = if (account.kind == OtpAccountKind.KEYTURN_ROTATING) {
                            "10-digit rotating"
                        } else {
                            "${account.digits}-digit TOTP"
                        }
                        Text(
                            text = "${account.label} · $kindLabel",
                            fontSize = 12.sp,
                            color = ZuneInkMuted,
                        )
                    }
                    IconButton(onClick = { onDeleteAccount(account.id) }) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete code ${account.issuer}",
                            tint = ZuneDenyRed,
                        )
                    }
                }
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }
        }

        // Section 2: Paired Servers & Audit Logs
        item {
            Spacer(modifier = Modifier.height(8.dp))
            SectionHeader(
                title = "Paired servers & audit logs",
                subtitle = "${ledgers.size} configured",
            )
        }
        items(ledgers, key = { "ledger:${it.id}" }) { ledger ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ledger.label,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Normal,
                        color = ZuneInkPrimary,
                    )
                    val transportLabel = when (ledger.transportKind) {
                        LedgerTransportKind.DEMO -> "Offline demo"
                        LedgerTransportKind.AICOMPUTER_BUNKER -> "Paired node"
                        LedgerTransportKind.KEYTURN_WEB -> "Switchboard"
                    }
                    val detail = ledger.directUrl?.takeIf { it.isNotBlank() } ?: transportLabel
                    Text(
                        text = "$transportLabel · $detail",
                        fontSize = 12.sp,
                        color = ZuneInkMuted,
                    )
                }
                IconButton(onClick = { onDeleteLedger(ledger.id) }) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = "Remove server ${ledger.label}",
                        tint = ZuneDenyRed,
                    )
                }
            }
            HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
        }

        // Section 3: Local Alert Rules
        item {
            Spacer(modifier = Modifier.height(8.dp))
            SectionHeader(
                title = "Notifications & local rules",
                subtitle = "Evaluated on-device after hash verification",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (needsNotificationPermission) {
                    OutlinedButton(
                        onClick = onRequestNotificationPermission,
                        shape = RoundedCornerShape(0.dp),
                        border = BorderStroke(1.dp, ZuneOrange),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneOrange),
                    ) {
                        Text("Enable approval notifications")
                    }
                }
                for (rule in settingsRuleItems) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = rule.title, fontSize = 14.sp, color = ZuneInkPrimary)
                            Text(text = rule.subtitle, fontSize = 12.sp, color = ZuneInkMuted)
                        }
                        Switch(
                            checked = rule.id in enabledRuleIds,
                            onCheckedChange = { onToggleRule(rule.id) },
                        )
                    }
                }
            }
            HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
        }

        // Section 4: Device Identity & Housekeeping
        item {
            Spacer(modifier = Modifier.height(8.dp))
            SectionHeader(
                title = "Device signing identity & storage",
                subtitle = "Keys never leave device hardware storage",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                identity?.let { id ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Signing public key", fontSize = 13.sp, color = ZuneInkMuted)
                            Text(
                                text = id.ed25519PublicKeyLabel.take(34) + "…",
                                fontSize = 13.sp,
                                color = ZuneInkPrimary,
                            )
                        }
                        IconButton(onClick = { onCopyIdentity(id.ed25519PublicKeyLabel) }) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy signing key", tint = ZuneInkMuted)
                        }
                    }
                }

                OutlinedButton(
                    onClick = onClearIgnoredCooldowns,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(0.dp),
                    border = BorderStroke(1.dp, ZuneHairline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkPrimary),
                ) {
                    Text("Clear ignored approval cooldowns")
                }

                OutlinedButton(
                    onClick = { showResetConfirm = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(0.dp),
                    border = BorderStroke(1.dp, ZuneDenyRed),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneDenyRed),
                ) {
                    Text("Reset all paired codes & servers")
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset all local data?") },
            text = {
                Text("This removes all enrolled verification codes, paired servers, and cached audit logs on this device.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirm = false
                        onResetAllData()
                    },
                ) {
                    Text("Reset", color = ZuneDenyRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            color = ZuneOrange,
        )
        Text(
            text = subtitle,
            fontSize = 12.sp,
            color = ZuneInkMuted,
        )
    }
}

@Composable
private fun EmptyRow(message: String) {
    Text(
        text = message,
        fontSize = 13.sp,
        color = ZuneInkMuted,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
    )
}
