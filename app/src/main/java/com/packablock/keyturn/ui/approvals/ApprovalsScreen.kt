package com.packablock.keyturn.ui.approvals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.packablock.keyturn.data.transport.ApprovalDecision
import com.packablock.keyturn.data.transport.ApprovalKind
import com.packablock.keyturn.data.transport.PendingApproval
import com.packablock.keyturn.ui.theme.ZuneAllowGreen
import com.packablock.keyturn.ui.theme.ZuneDenyRed
import com.packablock.keyturn.ui.theme.ZuneHairline
import com.packablock.keyturn.ui.theme.ZuneInkMuted
import com.packablock.keyturn.ui.theme.ZuneInkPrimary
import com.packablock.keyturn.ui.theme.ZuneMagenta
import com.packablock.keyturn.ui.theme.ZuneOrange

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
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
    ) {
        if (approvals.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "No pending approvals",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Light,
                        color = ZuneInkPrimary,
                    )
                    Text(
                        text = "When a paired server or policy gate requests sign-off, it will appear here with a 120-second timeout.",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Light,
                        color = ZuneInkMuted,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { onSimulateRequest(ApprovalKind.TWO_FACTOR) },
                            shape = RoundedCornerShape(0.dp),
                            border = BorderStroke(1.dp, ZuneHairline),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkPrimary),
                        ) {
                            Text("Test 2FA Prompt")
                        }
                        OutlinedButton(
                            onClick = { onSimulateRequest(ApprovalKind.BLOCK_ALERT) },
                            shape = RoundedCornerShape(0.dp),
                            border = BorderStroke(1.dp, ZuneHairline),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkPrimary),
                        ) {
                            Text("Test Audit Alert")
                        }
                    }
                }
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }
        } else {
            items(approvals, key = { it.requestId }) { item ->
                ApprovalSlab(
                    approval = item,
                    remainingSec = item.remainingSeconds(nowEpochSec),
                    onAllow = { onAllow(item) },
                    onDeny = { onDeny(item) },
                    onBan = { onBan(item) },
                )
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }
        }
    }
}

@Composable
private fun ApprovalSlab(
    approval: PendingApproval,
    remainingSec: Long,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onBan: () -> Unit,
) {
    val barColor = if (approval.kind == ApprovalKind.BLOCK_ALERT) ZuneDenyRed else ZuneMagenta

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(barColor),
        )
        Spacer(modifier = Modifier.width(14.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = approval.ledgerLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = ZuneOrange,
                )
                Text(
                    text = "${remainingSec}s left",
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum",
                        color = if (remainingSec <= 20) ZuneDenyRed else ZuneInkMuted,
                    ),
                )
            }

            Text(
                text = approval.title,
                fontSize = 24.sp,
                fontWeight = FontWeight.Light,
                color = ZuneInkPrimary,
            )
            Text(
                text = approval.detail,
                fontSize = 14.sp,
                color = ZuneInkPrimary.copy(alpha = 0.85f),
            )
            Text(
                text = "${approval.policyScope} · ${approval.requestId}",
                fontSize = 12.sp,
                color = ZuneInkMuted,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(0.dp),
                    border = BorderStroke(1.dp, ZuneDenyRed),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneDenyRed),
                ) {
                    Text(ApprovalDecision.DENY.name.lowercase().replaceFirstChar { it.uppercase() })
                }

                Button(
                    onClick = onAllow,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ZuneAllowGreen,
                        contentColor = Color.White,
                    ),
                ) {
                    Text("Allow")
                }
            }

            if (approval.kind == ApprovalKind.BLOCK_ALERT) {
                Button(
                    onClick = onBan,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ZuneDenyRed,
                        contentColor = Color.White,
                    ),
                ) {
                    Text("Ban Container")
                }
            }
        }
    }
}
