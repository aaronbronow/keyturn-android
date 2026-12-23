package com.packablock.keyturn.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.packablock.keyturn.R
import com.packablock.keyturn.core.security.AndroidKeystoreSeedVault
import com.packablock.keyturn.core.security.BiometricGate
import com.packablock.keyturn.core.security.DeviceKeyManager
import com.packablock.keyturn.core.yamlchain.YamlChainStore
import com.packablock.keyturn.data.AccountStore
import com.packablock.keyturn.data.transport.ApprovalDecision
import com.packablock.keyturn.data.transport.PendingApproval
import com.packablock.keyturn.push.KeyturnMessagingService
import com.packablock.keyturn.ui.activity.ActivityScreen
import com.packablock.keyturn.ui.approvals.ApprovalsScreen
import com.packablock.keyturn.ui.codes.CodesScreen
import com.packablock.keyturn.ui.pairing.AddAccountDialog
import com.packablock.keyturn.ui.theme.KeyturnTheme

class MainActivity : FragmentActivity() {

    private lateinit var controller: KeyturnController
    private val initialTabState = mutableIntStateOf(0)

    private val exportLogLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/x-yaml"),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val raw = controller.rawChainForSelectedLedger() ?: return@registerForActivityResult
        contentResolver.openOutputStream(uri)?.use { out ->
            out.write(raw.toByteArray(Charsets.UTF_8))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeyturnMessagingService.ensureChannel(this)

        controller = KeyturnController(
            accountStore = AccountStore.forContext(applicationContext),
            chainStore = YamlChainStore(applicationContext.filesDir),
            keyManager = DeviceKeyManager(AndroidKeystoreSeedVault(applicationContext)),
        )

        handleIncomingIntent(intent)

        setContent {
            KeyturnTheme {
                KeyturnAppShell(
                    controller = controller,
                    selectedTab = initialTabState.intValue,
                    onSelectTab = { initialTabState.intValue = it },
                    onCopyCode = ::copyCodeToClipboard,
                    onLaunchQrScanner = ::launchPlayServicesQrScanner,
                    onExportLog = { exportLogLauncher.launch("keyturn-audit-log.yaml") },
                    onRequireBiometric = ::runBiometricApproval,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (!intent.getStringExtra(KeyturnMessagingService.EXTRA_REQUEST_ID).isNullOrBlank()) {
            initialTabState.intValue = 1
            controller.refreshSelectedLedger()
            return
        }
        intent.dataString?.let { uriStr ->
            if (uriStr.startsWith("otpauth://") || uriStr.startsWith("keyturn://")) {
                controller.ingestQrPayload(uriStr)
            }
        }
    }

    private fun copyCodeToClipboard(code: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Verification code", code))
    }

    private fun launchPlayServicesQrScanner() {
        val scanner = GmsBarcodeScanning.getClient(this)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                barcode.rawValue?.let { controller.ingestQrPayload(it) }
            }
    }

    private fun runBiometricApproval(approval: PendingApproval, decision: ApprovalDecision) {
        val isBan = decision == ApprovalDecision.BAN_CONTAINER
        BiometricGate.authenticate(
            activity = this,
            title = getString(if (isBan) R.string.biometric_ban_title else R.string.biometric_allow_title),
            subtitle = getString(if (isBan) R.string.biometric_ban_subtitle else R.string.biometric_allow_subtitle),
            onSuccess = { controller.submitDecision(approval, decision) },
            onFailure = { /* Biometric cancelled or failed — fail closed, do not submit */ },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyturnAppShell(
    controller: KeyturnController,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onCopyCode: (String) -> Unit,
    onLaunchQrScanner: () -> Unit,
    onExportLog: () -> Unit,
    onRequireBiometric: (PendingApproval, ApprovalDecision) -> Unit,
) {
    val state by controller.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        controller.clearBanner()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val heading = when (selectedTab) {
                        0 -> "Keyturn · Codes"
                        1 -> "Keyturn · Approvals"
                        else -> "Keyturn · Activity"
                    }
                    Text(heading)
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = "Scan QR code")
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { onSelectTab(0) },
                    icon = { Icon(Icons.Outlined.Password, contentDescription = "Codes") },
                    label = { Text("Codes") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { onSelectTab(1) },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (state.pendingApprovals.isNotEmpty()) {
                                    Badge { Text("${state.pendingApprovals.size}") }
                                }
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.FactCheck, contentDescription = "Approvals")
                        }
                    },
                    label = { Text("Approvals") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { onSelectTab(2) },
                    icon = { Icon(Icons.Outlined.History, contentDescription = "Activity") },
                    label = { Text("Activity") },
                )
            }
        },
    ) { innerPadding ->
        when (selectedTab) {
            0 -> CodesScreen(
                accounts = state.accounts,
                nowEpochSec = state.nowEpochSec,
                onCopyCode = onCopyCode,
                onDeleteAccount = controller::deleteAccount,
                modifier = Modifier.padding(innerPadding),
            )

            1 -> ApprovalsScreen(
                approvals = state.pendingApprovals,
                nowEpochSec = state.nowEpochSec,
                onAllow = { onRequireBiometric(it, ApprovalDecision.ALLOW) },
                onDeny = { controller.submitDecision(it, ApprovalDecision.DENY) },
                onBan = { onRequireBiometric(it, ApprovalDecision.BAN_CONTAINER) },
                onSimulateRequest = controller::triggerSimulatedApproval,
                modifier = Modifier.padding(innerPadding),
            )

            else -> ActivityScreen(
                identity = state.identity,
                ledgers = state.ledgers,
                selectedLedgerId = state.selectedLedgerId,
                blocks = state.chainBlocks,
                verification = state.chainVerification,
                onSelectLedger = controller::selectLedger,
                onRefresh = controller::refreshSelectedLedger,
                onExportLog = onExportLog,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }

    if (showAddDialog) {
        AddAccountDialog(
            onDismiss = { showAddDialog = false },
            onLaunchQrScanner = onLaunchQrScanner,
            onSubmitUriOrJson = { controller.ingestQrPayload(it) },
            onSubmitManual = { issuer, label, secret ->
                controller.addManualAccount(issuer, label, secret)
            },
        )
    }
}
