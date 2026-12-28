package com.packablock.keyturn.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.packablock.keyturn.R
import com.packablock.keyturn.core.multikey.MultiKeyEventState
import com.packablock.keyturn.core.security.AndroidKeystoreSeedVault
import com.packablock.keyturn.core.security.BiometricGate
import com.packablock.keyturn.core.security.DeviceKeyManager
import com.packablock.keyturn.core.yamlchain.YamlChainStore
import com.packablock.keyturn.data.AccountStore
import com.packablock.keyturn.data.transport.ApprovalDecision
import com.packablock.keyturn.data.transport.PendingApproval
import com.packablock.keyturn.push.KeyturnMessagingService
import com.packablock.keyturn.sync.YamlChainSyncWorker
import com.packablock.keyturn.ui.activity.ActivityScreen
import com.packablock.keyturn.ui.approvals.ApprovalsScreen
import com.packablock.keyturn.ui.codes.CodesScreen
import com.packablock.keyturn.ui.pairing.AddAccountDialog
import com.packablock.keyturn.ui.settings.SettingsScreen
import com.packablock.keyturn.ui.theme.KeyturnTheme
import com.packablock.keyturn.ui.theme.ZuneGradientBrush
import com.packablock.keyturn.ui.theme.ZuneHairline
import com.packablock.keyturn.ui.theme.ZuneInkMuted
import com.packablock.keyturn.ui.theme.ZuneInkPrimary
import com.packablock.keyturn.ui.theme.ZuneMagenta
import com.packablock.keyturn.ui.theme.ZunePinstripeBackground

class MainActivity : FragmentActivity() {

    private lateinit var controller: KeyturnController
    private val initialTabState = mutableIntStateOf(0)
    private val notifGrantedState = mutableStateOf(true)

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifGrantedState.value = granted
    }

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
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        KeyturnMessagingService.ensureChannel(this)
        notifGrantedState.value = KeyturnMessagingService.canPostNotifications(this)
        runCatching { YamlChainSyncWorker.schedulePeriodicSafetyNet(applicationContext) }

        controller = KeyturnController(
            accountStore = AccountStore.forContext(applicationContext),
            chainStore = YamlChainStore(applicationContext.filesDir),
            keyManager = DeviceKeyManager(AndroidKeystoreSeedVault(applicationContext)),
            onChainNotification = { event ->
                KeyturnMessagingService.showChainRuleNotification(applicationContext, event)
            },
            onApprovalNotification = { approval ->
                KeyturnMessagingService.showPendingApprovalNotification(applicationContext, approval)
            },
            onMultiKeyNotification = { event ->
                KeyturnMessagingService.showMultiKeyNotification(applicationContext, event)
            },
        )

        handleIncomingIntent(intent)

        setContent {
            KeyturnTheme {
                KeyturnAppShell(
                    controller = controller,
                    selectedTab = initialTabState.intValue,
                    needsNotificationPermission = !notifGrantedState.value,
                    onSelectTab = { initialTabState.intValue = it },
                    onCopyCode = ::copyCodeToClipboard,
                    onLaunchQrScanner = ::launchPlayServicesQrScanner,
                    onExportLog = { exportLogLauncher.launch("keyturn-audit-log.yaml") },
                    onRequireBiometric = ::runBiometricApproval,
                    onRequireMultiKeyBiometric = ::runBiometricMultiKeyTurn,
                    onRequestNotificationPermission = ::requestNotificationsIfNeeded,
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

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun copyCodeToClipboard(code: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Verification code", code))
    }

    private fun launchPlayServicesQrScanner(onComplete: () -> Unit = {}) {
        val scanner = GmsBarcodeScanning.getClient(this)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                barcode.rawValue?.let {
                    controller.ingestQrPayload(it)
                    onComplete()
                }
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

    private fun runBiometricMultiKeyTurn(event: MultiKeyEventState, choice: String) {
        val isFastReject = choice.equals("reject", ignoreCase = true) || choice.equals("deny", ignoreCase = true)
        if (isFastReject) {
            controller.submitMultiKeyTurn(event, choice)
            return
        }
        BiometricGate.authenticate(
            activity = this,
            title = getString(R.string.biometric_multikey_title),
            subtitle = getString(R.string.biometric_multikey_subtitle),
            onSuccess = { controller.submitMultiKeyTurn(event, choice) },
            onFailure = { /* Biometric cancelled or failed — fail closed, do not submit */ },
        )
    }
}

@Composable
fun KeyturnAppShell(
    controller: KeyturnController,
    selectedTab: Int,
    needsNotificationPermission: Boolean = false,
    onSelectTab: (Int) -> Unit,
    onCopyCode: (String) -> Unit,
    onLaunchQrScanner: (onComplete: () -> Unit) -> Unit,
    onExportLog: () -> Unit,
    onRequireBiometric: (PendingApproval, ApprovalDecision) -> Unit,
    onRequireMultiKeyBiometric: (MultiKeyEventState, String) -> Unit = { _, _ -> },
    onRequestNotificationPermission: () -> Unit = {},
) {
    val state by controller.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    val pagerState = rememberPagerState(initialPage = selectedTab.coerceIn(0, 3), pageCount = { 4 })

    LaunchedEffect(selectedTab) {
        val target = selectedTab.coerceIn(0, 3)
        if (pagerState.currentPage != target) {
            pagerState.animateScrollToPage(target)
        }
    }

    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != selectedTab) {
            onSelectTab(pagerState.settledPage)
        }
    }

    LaunchedEffect(state.pendingTabNavigation) {
        val target = state.pendingTabNavigation ?: return@LaunchedEffect
        onSelectTab(target)
        controller.clearTabNavigation()
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        controller.clearBanner()
    }

    ZunePinstripeBackground(
        scrollProgressProvider = {
            pagerState.currentPage + pagerState.currentPageOffsetFraction
        },
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.navigationBarsPadding(),
                )
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = { showAddDialog = true },
                    shape = RoundedCornerShape(2.dp),
                    containerColor = ZuneMagenta,
                    contentColor = Color.White,
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
                    modifier = Modifier.navigationBarsPadding(),
                ) {
                    Icon(Icons.Outlined.QrCodeScanner, contentDescription = "Scan QR code")
                }
            },
            topBar = {
                ZuneHeaderAndPivotStrip(
                    selectedTab = selectedTab,
                    pendingCount = state.pendingApprovals.size + state.multiKeyEvents.size,
                    onSelectTab = onSelectTab,
                )
            },
        ) { innerPadding ->
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) { page ->
                when (page) {
                    0 -> CodesScreen(
                        accounts = state.accounts,
                        nowEpochSec = state.nowEpochSec,
                        onCopyCode = onCopyCode,
                        onDeleteAccount = controller::deleteAccount,
                    )

                    1 -> ApprovalsScreen(
                        approvals = state.pendingApprovals,
                        multiKeyEvents = state.multiKeyEvents,
                        currentChainTipIndex = state.chainBlocks.lastOrNull()?.index ?: 0,
                        nowEpochSec = state.nowEpochSec,
                        onAllow = { onRequireBiometric(it, ApprovalDecision.ALLOW) },
                        onDeny = { controller.submitDecision(it, ApprovalDecision.DENY) },
                        onIgnore = controller::ignoreApproval,
                        onBan = { onRequireBiometric(it, ApprovalDecision.BAN_CONTAINER) },
                        onMultiKeyTurn = onRequireMultiKeyBiometric,
                        onSimulateRequest = controller::triggerSimulatedApproval,
                        onSimulateMultiKey = controller::triggerSimulatedMultiKeyUnlock,
                    )

                    2 -> ActivityScreen(
                        identity = state.identity,
                        ledgers = state.ledgers,
                        selectedLedgerId = state.selectedLedgerId,
                        blocks = state.chainBlocks,
                        verification = state.chainVerification,
                        enabledRuleIds = state.enabledRuleIds,
                        liveSyncActive = state.liveSyncActive,
                        needsNotificationPermission = needsNotificationPermission,
                        onSelectLedger = controller::selectLedger,
                        onRefresh = controller::refreshSelectedLedger,
                        onExportLog = onExportLog,
                        onToggleRule = controller::toggleNotificationRule,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                    )

                    else -> SettingsScreen(
                        identity = state.identity,
                        accounts = state.accounts,
                        ledgers = state.ledgers,
                        enabledRuleIds = state.enabledRuleIds,
                        needsNotificationPermission = needsNotificationPermission,
                        onDeleteAccount = controller::deleteAccount,
                        onDeleteLedger = controller::deleteLedger,
                        onToggleRule = controller::toggleNotificationRule,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onCopyIdentity = onCopyCode,
                        onClearIgnoredCooldowns = controller::clearIgnoredCooldowns,
                        onResetAllData = controller::resetAllData,
                    )
                }
            }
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

@Composable
private fun ZuneHeaderAndPivotStrip(
    selectedTab: Int,
    pendingCount: Int,
    onSelectTab: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 10.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(20.dp)
                    .background(ZuneGradientBrush),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "keyturn",
                fontSize = 16.sp,
                fontWeight = FontWeight.Light,
                color = ZuneInkPrimary,
                letterSpacing = 0.5.sp,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "authenticator",
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraLight,
                color = ZuneInkMuted,
                letterSpacing = 0.5.sp,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        val pivotScrollState = rememberScrollState()
        LaunchedEffect(selectedTab) {
            val targetScroll = if (selectedTab >= 2) pivotScrollState.maxValue else 0
            pivotScrollState.animateScrollTo(targetScroll)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(pivotScrollState)
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            ZunePivotItem(
                label = "codes",
                selected = selectedTab == 0,
                badgeCount = 0,
                onClick = { onSelectTab(0) },
            )
            ZunePivotItem(
                label = "approvals",
                selected = selectedTab == 1,
                badgeCount = pendingCount,
                onClick = { onSelectTab(1) },
            )
            ZunePivotItem(
                label = "activity",
                selected = selectedTab == 2,
                badgeCount = 0,
                onClick = { onSelectTab(2) },
            )
            ZunePivotItem(
                label = "settings",
                selected = selectedTab == 3,
                badgeCount = 0,
                onClick = { onSelectTab(3) },
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = ZuneHairline, thickness = 1.dp)
    }
}

@Composable
private fun ZunePivotItem(
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            fontSize = 28.sp,
            fontWeight = FontWeight.Light,
            color = if (selected) ZuneInkPrimary else ZuneInkMuted,
            letterSpacing = (-0.5).sp,
        )
        if (badgeCount > 0) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "$badgeCount",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = ZuneMagenta,
            )
        }
    }
}
