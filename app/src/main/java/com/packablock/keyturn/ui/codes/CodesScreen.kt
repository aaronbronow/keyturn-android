package com.packablock.keyturn.ui.codes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.packablock.keyturn.core.otp.TotpEngine
import com.packablock.keyturn.data.OtpAccount
import com.packablock.keyturn.data.OtpAccountKind
import com.packablock.keyturn.ui.theme.ZuneGradientBrush
import com.packablock.keyturn.ui.theme.ZuneHairline
import com.packablock.keyturn.ui.theme.ZuneInkMuted
import com.packablock.keyturn.ui.theme.ZuneInkPrimary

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
                color = ZuneInkMuted,
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
    ) {
        items(accounts, key = { it.id }) { account ->
            OtpTunerSlab(
                account = account,
                nowEpochSec = nowEpochSec,
                onCopyCode = onCopyCode,
                onDelete = { onDeleteAccount(account.id) },
            )
            HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
        }
    }
}

@Composable
private fun OtpTunerSlab(
    account: OtpAccount,
    nowEpochSec: Long,
    onCopyCode: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val remaining = TotpEngine.remainingSeconds(nowEpochSec, account.periodSeconds)
    val progress = (remaining.toFloat() / account.periodSeconds.toFloat()).coerceIn(0f, 1f)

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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(enabled = copyValue.isNotEmpty()) { onCopyCode(copyValue) }
            .padding(vertical = 18.dp, horizontal = 20.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(ZuneGradientBrush),
        )
        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.issuer,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Normal,
                        color = ZuneInkPrimary,
                    )
                    Text(
                        text = account.label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Light,
                        color = ZuneInkMuted,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (copyValue.isNotEmpty()) onCopyCode(copyValue) }) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Copy code",
                            tint = ZuneInkMuted,
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "Remove ${account.issuer}",
                            tint = ZuneInkMuted,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = displayCode,
                style = TextStyle(
                    fontSize = if (displayCode.length > 8) 34.sp else 44.sp,
                    fontWeight = FontWeight.Light,
                    fontFeatureSettings = "tnum",
                    letterSpacing = 1.5.sp,
                    color = ZuneInkPrimary,
                ),
            )

            Spacer(modifier = Modifier.height(10.dp))

            ZuneTunerScale(
                progress = progress,
                remainingSeconds = remaining,
            )
        }
    }
}

/**
 * Quiet hairline countdown bar (0..30s) that stays visually subordinate to the OTP digits.
 */
@Composable
private fun ZuneTunerScale(
    progress: Float,
    remainingSeconds: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$remainingSeconds seconds remaining" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(10.dp),
        ) {
            val yLine = size.height * 0.5f
            val strokePx = 1.5.dp.toPx()
            drawLine(
                color = ZuneHairline,
                start = Offset(0f, yLine),
                end = Offset(size.width, yLine),
                strokeWidth = strokePx,
            )
            drawLine(
                color = ZuneInkMuted.copy(alpha = 0.55f),
                start = Offset(0f, yLine),
                end = Offset(progress * size.width, yLine),
                strokeWidth = strokePx,
            )
        }

        Text(
            text = "${remainingSeconds}s",
            style = TextStyle(
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                fontFeatureSettings = "tnum",
                color = ZuneInkMuted,
            ),
        )
    }
}
