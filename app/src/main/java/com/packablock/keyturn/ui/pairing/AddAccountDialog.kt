package com.packablock.keyturn.ui.pairing

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.packablock.keyturn.ui.theme.ZuneAllowGreen
import com.packablock.keyturn.ui.theme.ZuneBlack
import com.packablock.keyturn.ui.theme.ZuneCobalt
import com.packablock.keyturn.ui.theme.ZuneHairline
import com.packablock.keyturn.ui.theme.ZuneInkMuted
import com.packablock.keyturn.ui.theme.ZuneInkPrimary
import com.packablock.keyturn.ui.theme.ZuneMagenta
import com.packablock.keyturn.ui.theme.ZuneOrange
import com.packablock.keyturn.ui.theme.ZuneSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

private enum class AddAccountView {
    TILE_LIST,
    SCAN_QR,
    PASTE_CODE,
    MANUAL_ENTRY,
    DISCOVER_NETWORK,
}

private data class DiscoveredNode(
    val label: String,
    val url: String,
)

private val DefaultDiscoveryCandidates = listOf(
    DiscoveredNode("Keyturn NodeSim (Tailscale)", "https://ubuntu-dev.seagull-fahrenheit.ts.net"),
    DiscoveredNode("Keyturn NodeSim (Tailscale IP)", "http://100.108.40.3:8090"),
    DiscoveredNode("Local Keyturn Switchboard", "http://100.114.84.122:8080"),
)

@Composable
fun AddAccountDialog(
    onDismiss: () -> Unit,
    onLaunchQrScanner: (onComplete: () -> Unit) -> Unit,
    onSubmitUriOrJson: (String) -> Unit,
    onSubmitManual: (issuer: String, label: String, secret: String) -> Unit,
) {
    var currentView by remember { mutableStateOf(AddAccountView.TILE_LIST) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler(enabled = currentView != AddAccountView.TILE_LIST) {
            currentView = AddAccountView.TILE_LIST
        }

        Surface(
            shape = RoundedCornerShape(0.dp),
            color = ZuneSurface,
            border = BorderStroke(1.dp, ZuneHairline),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .padding(20.dp),
            ) {
                AnimatedContent(
                    targetState = currentView,
                    transitionSpec = {
                        val movingForward = targetState != AddAccountView.TILE_LIST
                        if (movingForward) {
                            (slideInHorizontally(
                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                initialOffsetX = { fullWidth -> fullWidth },
                            ) + fadeIn(tween(200))) togetherWith (slideOutHorizontally(
                                animationSpec = tween(240, easing = FastOutSlowInEasing),
                                targetOffsetX = { fullWidth -> -fullWidth },
                            ) + fadeOut(tween(160)))
                        } else {
                            (slideInHorizontally(
                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                initialOffsetX = { fullWidth -> -fullWidth },
                            ) + fadeIn(tween(200))) togetherWith (slideOutHorizontally(
                                animationSpec = tween(240, easing = FastOutSlowInEasing),
                                targetOffsetX = { fullWidth -> fullWidth },
                            ) + fadeOut(tween(160)))
                        }
                    },
                    label = "metro_scan_modal_transition",
                ) { view ->
                    when (view) {
                        AddAccountView.TILE_LIST -> MetroActionTileList(
                            onSelectScanQr = { currentView = AddAccountView.SCAN_QR },
                            onSelectPasteCode = { currentView = AddAccountView.PASTE_CODE },
                            onSelectManual = { currentView = AddAccountView.MANUAL_ENTRY },
                            onSelectDiscover = { currentView = AddAccountView.DISCOVER_NETWORK },
                        )

                        AddAccountView.SCAN_QR -> ScanQrCameraPane(
                            onBack = { currentView = AddAccountView.TILE_LIST },
                            onLaunchScanner = { onLaunchQrScanner(onDismiss) },
                        )

                        AddAccountView.PASTE_CODE -> PasteCodePane(
                            onBack = { currentView = AddAccountView.TILE_LIST },
                            onSubmit = { payload ->
                                onSubmitUriOrJson(payload)
                                onDismiss()
                            },
                        )

                        AddAccountView.MANUAL_ENTRY -> ManualEntryPane(
                            onBack = { currentView = AddAccountView.TILE_LIST },
                            onSubmit = { issuer, label, secret ->
                                onSubmitManual(issuer, label, secret)
                                onDismiss()
                            },
                        )

                        AddAccountView.DISCOVER_NETWORK -> DiscoverNetworkPane(
                            onBack = { currentView = AddAccountView.TILE_LIST },
                            onConnect = { url ->
                                onSubmitUriOrJson(url)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetroActionTileList(
    onSelectScanQr: () -> Unit,
    onSelectPasteCode: () -> Unit,
    onSelectManual: () -> Unit,
    onSelectDiscover: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetroTileRow(
            icon = Icons.Outlined.QrCodeScanner,
            tileColor = ZuneMagenta,
            title = "Scan QR Code",
            subtitle = "Use camera to scan otpauth or pairing QR",
            onClick = onSelectScanQr,
        )
        MetroTileRow(
            icon = Icons.Outlined.ContentPaste,
            tileColor = ZuneOrange,
            title = "Paste Code",
            subtitle = "otpauth://, keyturn://, or node JSON",
            onClick = onSelectPasteCode,
        )
        MetroTileRow(
            icon = Icons.Outlined.Keyboard,
            tileColor = ZuneCobalt,
            title = "Enter Code Manually",
            subtitle = "Type service name and Base32 setup key",
            onClick = onSelectManual,
        )
        MetroTileRow(
            icon = Icons.Outlined.Radar,
            tileColor = ZuneAllowGreen,
            title = "Discover on Network",
            subtitle = "Find Keyturn servers on LAN or Tailscale",
            onClick = onSelectDiscover,
        )
    }
}

@Composable
private fun MetroTileRow(
    icon: ImageVector,
    tileColor: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .background(tileColor, RoundedCornerShape(0.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Light,
                color = ZuneInkPrimary,
                letterSpacing = (-0.2).sp,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                color = ZuneInkMuted,
            )
        }
    }
}

@Composable
private fun MetroSubPaneHeader(
    title: String,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .clickable(onClick = onBack)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Back",
                tint = ZuneInkPrimary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title.lowercase(),
                fontSize = 22.sp,
                fontWeight = FontWeight.Light,
                color = ZuneInkPrimary,
                letterSpacing = (-0.3).sp,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun ScanQrCameraPane(
    onBack: () -> Unit,
    onLaunchScanner: () -> Unit,
) {
    LaunchedEffect(Unit) {
        delay(260)
        onLaunchScanner()
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetroSubPaneHeader(title = "Scan QR Code", onBack = onBack)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.25f)
                .background(ZuneBlack)
                .border(1.dp, ZuneHairline),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(28.dp)) {
                val corner = 24.dp.toPx()
                val stroke = 2.5.dp.toPx()
                val w = size.width
                val h = size.height
                // Top-left
                drawLine(ZuneMagenta, Offset(0f, 0f), Offset(corner, 0f), stroke)
                drawLine(ZuneMagenta, Offset(0f, 0f), Offset(0f, corner), stroke)
                // Top-right
                drawLine(ZuneMagenta, Offset(w, 0f), Offset(w - corner, 0f), stroke)
                drawLine(ZuneMagenta, Offset(w, 0f), Offset(w, corner), stroke)
                // Bottom-left
                drawLine(ZuneMagenta, Offset(0f, h), Offset(corner, h), stroke)
                drawLine(ZuneMagenta, Offset(0f, h), Offset(0f, h - corner), stroke)
                // Bottom-right
                drawLine(ZuneMagenta, Offset(w, h), Offset(w - corner, h), stroke)
                drawLine(ZuneMagenta, Offset(w, h), Offset(w, h - corner), stroke)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Outlined.QrCodeScanner,
                    contentDescription = null,
                    tint = ZuneInkMuted,
                    modifier = Modifier.size(36.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Point camera at QR code",
                    fontSize = 13.sp,
                    color = ZuneInkMuted,
                )
            }
        }

        Button(
            onClick = onLaunchScanner,
            shape = RoundedCornerShape(0.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ZuneMagenta,
                contentColor = Color.White,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Open camera scanner")
        }
    }
}

@Composable
private fun PasteCodePane(
    onBack: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var pastePayload by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetroSubPaneHeader(title = "Paste Code", onBack = onBack)

        OutlinedTextField(
            value = pastePayload,
            onValueChange = { pastePayload = it },
            label = { Text("Paste otpauth://, keyturn://, or pairing JSON") },
            singleLine = true,
            shape = RoundedCornerShape(0.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val clip = clipboard.getText()?.text?.trim().orEmpty()
                    if (clip.isNotEmpty()) {
                        pastePayload = clip
                    }
                },
                shape = RoundedCornerShape(0.dp),
                border = BorderStroke(1.dp, ZuneHairline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkPrimary),
                modifier = Modifier.weight(1f),
            ) {
                Text("From clipboard")
            }

            Button(
                onClick = { onSubmit(pastePayload.trim()) },
                enabled = pastePayload.isNotBlank(),
                shape = RoundedCornerShape(0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ZuneMagenta,
                    contentColor = Color.White,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Text("Add")
            }
        }
    }
}

@Composable
private fun ManualEntryPane(
    onBack: () -> Unit,
    onSubmit: (issuer: String, label: String, secret: String) -> Unit,
) {
    var issuer by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MetroSubPaneHeader(title = "Enter Code Manually", onBack = onBack)

        OutlinedTextField(
            value = issuer,
            onValueChange = { issuer = it },
            label = { Text("Service name") },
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

        Spacer(modifier = Modifier.height(2.dp))

        Button(
            onClick = { onSubmit(issuer.trim(), label.trim(), secret.trim()) },
            enabled = secret.isNotBlank(),
            shape = RoundedCornerShape(0.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ZuneMagenta,
                contentColor = Color.White,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Add")
        }
    }
}

@Composable
private fun DiscoverNetworkPane(
    onBack: () -> Unit,
    onConnect: (String) -> Unit,
) {
    var scanning by remember { mutableStateOf(true) }
    var discovered by remember { mutableStateOf<List<DiscoveredNode>>(emptyList()) }
    var scanNonce by remember { mutableIntStateOf(0) }
    var customUrl by remember { mutableStateOf("") }

    LaunchedEffect(scanNonce) {
        scanning = true
        discovered = probeKeyturnNodes(DefaultDiscoveryCandidates)
        scanning = false
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetroSubPaneHeader(title = "Discover on Network", onBack = onBack)

        if (scanning) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(vertical = 8.dp),
            ) {
                CircularProgressIndicator(
                    color = ZuneAllowGreen,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Scanning local & Tailscale nodes...",
                    fontSize = 14.sp,
                    color = ZuneInkMuted,
                )
            }
        } else if (discovered.isEmpty()) {
            Text(
                text = "No reachable Keyturn nodes found automatically.",
                fontSize = 13.sp,
                color = ZuneInkMuted,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                discovered.forEach { node ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ZuneBlack)
                            .border(1.dp, ZuneHairline)
                            .clickable { onConnect(node.url) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(ZuneAllowGreen),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = node.label,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = ZuneInkPrimary,
                            )
                            Text(
                                text = node.url,
                                fontSize = 12.sp,
                                color = ZuneInkMuted,
                            )
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = customUrl,
            onValueChange = { customUrl = it },
            label = { Text("Server URL (http:// or https://)") },
            singleLine = true,
            shape = RoundedCornerShape(0.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = { scanNonce++ },
                enabled = !scanning,
                shape = RoundedCornerShape(0.dp),
                border = BorderStroke(1.dp, ZuneHairline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneInkPrimary),
                modifier = Modifier.weight(1f),
            ) {
                Text("Rescan")
            }

            Button(
                onClick = { onConnect(customUrl.trim()) },
                enabled = customUrl.trim().startsWith("http://") || customUrl.trim().startsWith("https://"),
                shape = RoundedCornerShape(0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ZuneAllowGreen,
                    contentColor = Color.White,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Text("Connect")
            }
        }
    }
}

private suspend fun probeKeyturnNodes(candidates: List<DiscoveredNode>): List<DiscoveredNode> =
    withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder()
            .connectTimeout(1200, TimeUnit.MILLISECONDS)
            .readTimeout(1200, TimeUnit.MILLISECONDS)
            .build()

        candidates.filter { node ->
            runCatching {
                val req = Request.Builder()
                    .url("${node.url.trimEnd('/')}/healthz")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp -> resp.isSuccessful }
            }.getOrDefault(false)
        }
    }
