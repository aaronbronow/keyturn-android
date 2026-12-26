package com.packablock.keyturn.ui.activity

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.packablock.keyturn.core.multikey.MultiKeyReducer
import com.packablock.keyturn.core.security.DeviceIdentity
import com.packablock.keyturn.core.yamlchain.YamlChainBlock
import com.packablock.keyturn.core.yamlchain.YamlChainVerification
import com.packablock.keyturn.data.PairedLedger
import com.packablock.keyturn.ui.theme.ZuneAllowGreen
import com.packablock.keyturn.ui.theme.ZuneDenyRed
import com.packablock.keyturn.ui.theme.ZuneHairline
import com.packablock.keyturn.ui.theme.ZuneInkMuted
import com.packablock.keyturn.ui.theme.ZuneInkPrimary
import com.packablock.keyturn.ui.theme.ZuneMagenta
import com.packablock.keyturn.ui.theme.ZuneOrange

private data class RuleToggleItem(
    val id: String,
    val title: String,
    val subtitle: String,
)

private val builtInRuleItems = listOf(
    RuleToggleItem(
        id = "notify-agent-birth",
        title = "New agent created",
        subtitle = "Alert when an agent_birth entry joins the audit log",
    ),
    RuleToggleItem(
        id = "notify-acl-widened",
        title = "Permissions updated",
        subtitle = "High-priority alert when acl_updated changes access",
    ),
    RuleToggleItem(
        id = "notify-multikey-commit",
        title = "Timed lock completed",
        subtitle = "Quiet digest when a multi-key unlock commits",
    ),
)

@Composable
fun ActivityScreen(
    identity: DeviceIdentity?,
    ledgers: List<PairedLedger>,
    selectedLedgerId: String?,
    blocks: List<YamlChainBlock>,
    verification: YamlChainVerification,
    enabledRuleIds: Set<String> = emptySet(),
    liveSyncActive: Boolean = false,
    needsNotificationPermission: Boolean = false,
    onSelectLedger: (String) -> Unit,
    onRefresh: () -> Unit,
    onExportLog: () -> Unit,
    onToggleRule: (String) -> Unit = {},
    onRequestNotificationPermission: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var showRules by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
    ) {
        if (ledgers.isNotEmpty()) {
            item {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(ledgers, key = { it.id }) { ledger ->
                        val selected = ledger.id == selectedLedgerId
                        Column(
                            modifier = Modifier.clickable { onSelectLedger(ledger.id) },
                        ) {
                            Text(
                                text = ledger.label,
                                fontSize = 15.sp,
                                fontWeight = if (selected) FontWeight.Normal else FontWeight.Light,
                                color = if (selected) ZuneInkPrimary else ZuneInkMuted,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .width(36.dp)
                                        .height(2.dp)
                                        .background(ZuneMagenta),
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (verification.valid) {
                            "Verified audit log · ${verification.blockCount} entries"
                        } else {
                            "Integrity check failed (${verification.tamperedComponent ?: "unknown"})"
                        },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Normal,
                        color = if (verification.valid) ZuneAllowGreen else ZuneDenyRed,
                    )
                    Row {
                        IconButton(onClick = { showRules = !showRules }) {
                            Icon(
                                Icons.Outlined.NotificationsActive,
                                contentDescription = "Notification rules",
                                tint = if (showRules) ZuneOrange else ZuneInkMuted,
                            )
                        }
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Sync ledger", tint = ZuneInkMuted)
                        }
                        IconButton(onClick = onExportLog) {
                            Icon(Icons.Outlined.Download, contentDescription = "Export verified log", tint = ZuneInkMuted)
                        }
                    }
                }

                val liveSuffix = if (liveSyncActive) " · live sync active" else ""
                Text(
                    text = "Segment budget: ${verification.blockCount} / ${MultiKeyReducer.MAX_SEGMENT_BLOCKS}$liveSuffix",
                    fontSize = 12.sp,
                    color = if (liveSyncActive) ZuneOrange else ZuneInkMuted,
                )

                verification.headMetaHash?.let { head ->
                    Text(
                        text = "Latest digest: ${head.take(16)}…",
                        fontSize = 12.sp,
                        color = ZuneInkMuted,
                    )
                }

                identity?.let { id ->
                    Text(
                        text = "Device signing key: ${id.ed25519PublicKeyBase64.take(16)}…",
                        fontSize = 12.sp,
                        color = ZuneInkMuted,
                    )
                }

                if (needsNotificationPermission) {
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = onRequestNotificationPermission,
                        shape = RoundedCornerShape(0.dp),
                        border = BorderStroke(1.dp, ZuneOrange),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneOrange),
                    ) {
                        Text("Enable approval notifications")
                    }
                }
            }
            HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
        }

        if (showRules) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Local alert rules",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = ZuneOrange,
                    )
                    for (rule in builtInRuleItems) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = rule.title,
                                    fontSize = 14.sp,
                                    color = ZuneInkPrimary,
                                )
                                Text(
                                    text = rule.subtitle,
                                    fontSize = 12.sp,
                                    color = ZuneInkMuted,
                                )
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
        }

        items(blocks.reversed(), key = { "${it.index}:${it.metaHash}" }) { block ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "#${block.index} · ${block.eventType}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Normal,
                        color = ZuneInkPrimary,
                    )
                    Text(
                        text = block.timestamp.take(19).replace('T', ' '),
                        style = TextStyle(
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum",
                            color = ZuneInkMuted,
                        ),
                    )
                }
                Text(
                    text = block.summary,
                    fontSize = 14.sp,
                    color = ZuneInkPrimary.copy(alpha = 0.85f),
                )
                Text(
                    text = "digest ${block.metaHash.take(16)}",
                    fontSize = 12.sp,
                    color = ZuneInkMuted,
                )
            }
            HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
        }
    }
}
