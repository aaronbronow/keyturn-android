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
import com.packablock.keyturn.core.multikey.MultiKeyEventState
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
    multiKeyEvents: List<MultiKeyEventState> = emptyList(),
    currentChainTipIndex: Int = 0,
    nowEpochSec: Long,
    onAllow: (PendingApproval) -> Unit,
    onDeny: (PendingApproval) -> Unit,
    onIgnore: (PendingApproval) -> Unit = {},
    onBan: (PendingApproval) -> Unit,
    onMultiKeyTurn: (MultiKeyEventState, String) -> Unit = { _, _ -> },
    onSimulateRequest: (ApprovalKind) -> Unit,
    onSimulateMultiKey: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
    ) {
        if (approvals.isEmpty() && multiKeyEvents.isEmpty()) {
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
                        text = "When a paired server, policy gate, or timed lock requests sign-off, it will appear here with a live countdown.",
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
                    OutlinedButton(
                        onClick = onSimulateMultiKey,
                        shape = RoundedCornerShape(0.dp),
                        border = BorderStroke(1.dp, ZuneOrange),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneOrange),
                    ) {
                        Text("Test 2-of-2 Unlock")
                    }
                }
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }
        } else {
            items(multiKeyEvents, key = { "mk:${it.topic}:${it.eventId}" }) { event ->
                val remainingSec = if (event.expiresAtMs > 0L) {
                    ((event.expiresAtMs / 1000L) - nowEpochSec).coerceAtLeast(0L)
                } else {
                    null
                }
                val firstTurnIdx = event.validTurns.minOfOrNull { it.blockIndex }
                val currentSpan = if (firstTurnIdx != null && currentChainTipIndex >= firstTurnIdx) {
                    currentChainTipIndex - firstTurnIdx
                } else {
                    0
                }
                MultiKeyEventSlab(
                    event = event,
                    remainingSec = remainingSec,
                    currentBlockSpan = currentSpan,
                    onTurnChoice = { choice -> onMultiKeyTurn(event, choice) },
                )
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }

            items(approvals, key = { it.requestId }) { item ->
                ApprovalSlab(
                    approval = item,
                    remainingSec = item.remainingSeconds(nowEpochSec),
                    onAllow = { onAllow(item) },
                    onDeny = { onDeny(item) },
                    onIgnore = { onIgnore(item) },
                    onBan = { onBan(item) },
                )
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }
        }
    }
}

@Composable
private fun MultiKeyEventSlab(
    event: MultiKeyEventState,
    remainingSec: Long?,
    currentBlockSpan: Int,
    onTurnChoice: (String) -> Unit,
) {
    val label = when (event.intent) {
        "unlock" -> "Timed Lock"
        "distance_lock" -> "Distance-Gated Lock"
        "vote" -> "Multi-Key Vote"
        else -> "Multi-Key Approval"
    }
    val dtlExceeded = event.validTurns.isNotEmpty() &&
        event.distanceToLiveBlocks > 0 &&
        currentBlockSpan >= event.distanceToLiveBlocks
    val blocksLeft = (event.distanceToLiveBlocks - currentBlockSpan).coerceAtLeast(0)
    val accentColor = if (dtlExceeded) ZuneDenyRed else ZuneOrange
    val actionChoices = if (event.choices.isNotEmpty()) event.choices else listOf(event.intent)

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
                .background(accentColor),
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
                    text = if (dtlExceeded) {
                        "Block-Distance Exceeded · $currentBlockSpan / ${event.distanceToLiveBlocks} blocks"
                    } else {
                        "$label · ${event.validTurns.size} of ${event.quorumRequired} keys"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = accentColor,
                )
                Text(
                    text = if (remainingSec != null) {
                        "${remainingSec}s left"
                    } else {
                        "$blocksLeft blocks left"
                    },
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum",
                        color = if ((remainingSec != null && remainingSec <= 15) || dtlExceeded) ZuneDenyRed else ZuneInkMuted,
                    ),
                )
            }

            Text(
                text = event.message.ifBlank { event.topic },
                fontSize = 24.sp,
                fontWeight = FontWeight.Light,
                color = ZuneInkPrimary,
            )
            Text(
                text = when {
                    dtlExceeded -> "Too many blocks arrived after Key #1 — quorum cannot commit (fail-closed)."
                    remainingSec == null -> "No time limit · valid for $blocksLeft more blocks or until chain rollover · ${event.eventId}"
                    else -> "${event.topic} · span $currentBlockSpan / ${event.distanceToLiveBlocks} blocks · ${event.eventId}"
                },
                fontSize = 12.sp,
                color = if (dtlExceeded) ZuneDenyRed else ZuneInkMuted,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (choice in actionChoices) {
                    val buttonLabel = when {
                        (event.intent == "unlock" || event.intent == "distance_lock") &&
                            (choice == "unlock" || choice == "distance_lock") -> "Turn Key"
                        event.intent == "vote" -> "Vote: $choice"
                        else -> choice.replaceFirstChar { it.uppercase() }
                    }
                    val isReject = choice.equals("reject", ignoreCase = true) ||
                        choice.equals("deny", ignoreCase = true)
                    if (isReject) {
                        OutlinedButton(
                            onClick = { onTurnChoice(choice) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(0.dp),
                            border = BorderStroke(1.dp, ZuneDenyRed),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneDenyRed),
                        ) {
                            Text(buttonLabel)
                        }
                    } else {
                        Button(
                            onClick = { onTurnChoice(choice) },
                            enabled = !dtlExceeded,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ZuneOrange,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(if (dtlExceeded) "Blocked (DTL Exceeded)" else buttonLabel)
                        }
                    }
                }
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
    onIgnore: () -> Unit,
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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

                OutlinedButton(
                    onClick = onIgnore,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(0.dp),
                    border = BorderStroke(1.dp, ZuneHairline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkMuted),
                ) {
                    Text("Ignore")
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
