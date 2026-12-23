package com.packablock.keyturn.ui.codes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.packablock.keyturn.core.otp.TotpEngine
import com.packablock.keyturn.data.OtpAccount
import com.packablock.keyturn.data.OtpAccountKind

@Composable
fun CodesScreen(
    accounts: List<OtpAccount>,
    nowEpochSec: Long,
    onCopyCode: (String) -> Unit,
    onDeleteAccount: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (accounts.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No verification codes yet. Tap the scan button to add an account or policy gate.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(accounts, key = { it.id }) { account ->
            OtpAccountCard(
                account = account,
                nowEpochSec = nowEpochSec,
                onCopyCode = onCopyCode,
                onDelete = { onDeleteAccount(account.id) },
            )
        }
        item { Spacer(modifier = Modifier.height(72.dp)) }
    }
}

@Composable
private fun OtpAccountCard(
    account: OtpAccount,
    nowEpochSec: Long,
    onCopyCode: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val remaining = TotpEngine.remainingSeconds(nowEpochSec, account.periodSeconds)
    val progress = remaining.toFloat() / account.periodSeconds.toFloat()

    val (displayCode, copyValue) = if (
        account.kind == OtpAccountKind.KEYTURN_ROTATING &&
        account.startStep != null &&
        !account.prefixSchedule.isNullOrEmpty()
    ) {
        val step = TotpEngine.timeStep(nowEpochSec, account.periodSeconds)
        val idx = (step - account.startStep).toInt()
        if (idx in account.prefixSchedule.indices) {
            val totp6 = TotpEngine.totpCodeFromBase32(
                base32Secret = account.secretBase32,
                epochSeconds = nowEpochSec,
                periodSeconds = account.periodSeconds,
                digits = 6,
                algorithm = account.algorithm,
            )
            val phone = TotpEngine.formatPhone10(account.prefixSchedule[idx], totp6)
            phone.pretty to phone.raw10
        } else {
            "Expired" to ""
        }
    } else if (
        account.kind == OtpAccountKind.KEYTURN_ROTATING &&
        !account.epochKey.isNullOrBlank() &&
        account.slot != null
    ) {
        val phone = TotpEngine.keyturnCode(
            base32Secret = account.secretBase32,
            epochKey = account.epochKey,
            slot = account.slot,
            epochSeconds = nowEpochSec,
            periodSeconds = account.periodSeconds,
        )
        phone.pretty to phone.raw10
    } else {
        val raw = TotpEngine.totpCodeFromBase32(
            base32Secret = account.secretBase32,
            epochSeconds = nowEpochSec,
            periodSeconds = account.periodSeconds,
            digits = account.digits,
            algorithm = account.algorithm,
        )
        val formatted = if (raw.length == 6) "${raw.substring(0, 3)} ${raw.substring(3, 6)}" else raw
        formatted to raw
    }

    val ringColor = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCopyCode(copyValue) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.issuer,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = account.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Remove ${account.issuer}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayCode,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (displayCode.length > 8) 26.sp else 32.sp,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.primary,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .semantics { contentDescription = "$remaining seconds remaining" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawArc(
                                color = trackColor,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = Stroke(width = 4.dp.toPx()),
                            )
                            drawArc(
                                color = ringColor,
                                startAngle = -90f,
                                sweepAngle = 360f * progress,
                                useCenter = false,
                                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                        Text(
                            text = "$remaining",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = ringColor,
                        )
                    }

                    IconButton(onClick = { onCopyCode(copyValue) }) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Copy code",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
