package com.packablock.keyturn.ui.approvals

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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.packablock.keyturn.data.transport.ApprovalDecision
import com.packablock.keyturn.data.transport.ApprovalKind
import com.packablock.keyturn.data.transport.PendingApproval
import com.packablock.keyturn.ui.theme.AllowGreenLight
import com.packablock.keyturn.ui.theme.DenyRedLight

@Composable
fun ApprovalsScreen(
    approvals: List<PendingApproval>,
    nowEpochSec: Long,
    onAllow: (PendingApproval) -> Unit,
    onDeny: (PendingApproval) -> Unit,
    onBan: (PendingApproval) -> Unit,
    onSimulateRequest: (ApprovalKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (approvals.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "No pending approvals",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "When a paired server or policy gate requests sign-off, it will appear here with a 120-second timeout.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onSimulateRequest(ApprovalKind.TWO_FACTOR) }) {
                                Text("Test 2FA Prompt")
                            }
                            OutlinedButton(onClick = { onSimulateRequest(ApprovalKind.BLOCK_ALERT) }) {
                                Text("Test Audit Alert")
                            }
                        }
                    }
                }
            }
        } else {
            items(approvals, key = { it.requestId }) { item ->
                ApprovalCard(
                    approval = item,
                    remainingSec = item.remainingSeconds(nowEpochSec),
                    onAllow = { onAllow(item) },
                    onDeny = { onDeny(item) },
                    onBan = { onBan(item) },
                )
            }
        }
        item { Spacer(modifier = Modifier.height(72.dp)) }
    }
}

@Composable
private fun ApprovalCard(
    approval: PendingApproval,
    remainingSec: Long,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onBan: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = approval.ledgerLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "${remainingSec}s left",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    color = if (remainingSec <= 20) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = approval.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = approval.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "${approval.policyScope} · ${approval.requestId}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DenyRedLight),
                ) {
                    Text(ApprovalDecision.DENY.name.lowercase().replaceFirstChar { it.uppercase() })
                }

                Button(
                    onClick = onAllow,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = AllowGreenLight),
                ) {
                    Text("Allow")
                }
            }

            if (approval.kind == ApprovalKind.BLOCK_ALERT) {
                Button(
                    onClick = onBan,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Ban Container")
                }
            }
        }
    }
}
