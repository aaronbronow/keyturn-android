package com.packablock.keyturn.ui

import com.packablock.keyturn.core.otp.OtpUriParser
import com.packablock.keyturn.core.otp.ParsedQrPayload
import com.packablock.keyturn.core.otp.TotpEngine
import com.packablock.keyturn.core.security.DeviceIdentity
import com.packablock.keyturn.core.security.DeviceKeyManager
import com.packablock.keyturn.core.yamlchain.YamlChainBlock
import com.packablock.keyturn.core.yamlchain.YamlChainStore
import com.packablock.keyturn.core.yamlchain.YamlChainVerification
import com.packablock.keyturn.data.AccountStore
import com.packablock.keyturn.data.LedgerTransportKind
import com.packablock.keyturn.data.OtpAccount
import com.packablock.keyturn.data.OtpAccountKind
import com.packablock.keyturn.data.PairedLedger
import com.packablock.keyturn.data.PersistedAppState
import com.packablock.keyturn.data.transport.ApprovalDecision
import com.packablock.keyturn.data.transport.ApprovalKind
import com.packablock.keyturn.data.transport.BunkerRelayTransport
import com.packablock.keyturn.data.transport.DemoLedgerTransport
import com.packablock.keyturn.data.transport.KeyturnWebTransport
import com.packablock.keyturn.data.transport.LedgerSyncTransport
import com.packablock.keyturn.data.transport.PendingApproval
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

data class KeyturnUiState(
    val nowEpochSec: Long = Instant.now().epochSecond,
    val identity: DeviceIdentity? = null,
    val accounts: List<OtpAccount> = emptyList(),
    val ledgers: List<PairedLedger> = emptyList(),
    val selectedLedgerId: String? = null,
    val pendingApprovals: List<PendingApproval> = emptyList(),
    val chainBlocks: List<YamlChainBlock> = emptyList(),
    val chainVerification: YamlChainVerification = YamlChainVerification(true, 0, null),
    val statusBanner: String? = null,
    val isBusy: Boolean = false,
)

class KeyturnController(
    private val accountStore: AccountStore,
    private val chainStore: YamlChainStore,
    private val keyManager: DeviceKeyManager,
    private val demoTransport: DemoLedgerTransport = DemoLedgerTransport(chainStore),
    private val bunkerTransport: BunkerRelayTransport = BunkerRelayTransport(keyManager),
    private val keyturnWebTransport: KeyturnWebTransport = KeyturnWebTransport(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val _state = MutableStateFlow(KeyturnUiState())
    val state: StateFlow<KeyturnUiState> = _state.asStateFlow()

    init {
        val identity = keyManager.getIdentity()
        val persisted = accountStore.load()
        val ledgers = persisted.ledgers.ifEmpty { listOf(defaultDemoLedger()) }
        val accounts = persisted.accounts.ifEmpty { defaultDemoAccounts() }
        if (persisted.ledgers.isEmpty() || persisted.accounts.isEmpty()) {
            accountStore.save(PersistedAppState(accounts = accounts, ledgers = ledgers))
        }
        val selectedId = ledgers.firstOrNull()?.id
        ledgers.filter { it.transportKind == LedgerTransportKind.DEMO }.forEach {
            demoTransport.seedDemoChainIfEmpty(it)
        }
        _state.value = KeyturnUiState(
            nowEpochSec = Instant.now().epochSecond,
            identity = identity,
            accounts = accounts,
            ledgers = ledgers,
            selectedLedgerId = selectedId,
            chainBlocks = selectedId?.let { chainStore.readBlocks(it) }.orEmpty(),
            chainVerification = selectedId?.let { chainStore.verify(it) }
                ?: YamlChainVerification(true, 0, null),
        )
        startTicker()
    }

    private fun startTicker() {
        scope.launch {
            while (isActive) {
                delay(1_000L)
                val now = Instant.now().epochSecond
                _state.update { current ->
                    current.copy(
                        nowEpochSec = now,
                        pendingApprovals = current.pendingApprovals.filterNot { it.isExpired(now) },
                    )
                }
            }
        }
    }

    private fun transportFor(ledger: PairedLedger): LedgerSyncTransport = when (ledger.transportKind) {
        LedgerTransportKind.DEMO -> demoTransport
        LedgerTransportKind.AICOMPUTER_BUNKER -> bunkerTransport
        LedgerTransportKind.KEYTURN_WEB -> keyturnWebTransport
    }

    fun clearBanner() {
        _state.update { it.copy(statusBanner = null) }
    }

    fun selectLedger(ledgerId: String) {
        _state.update {
            it.copy(
                selectedLedgerId = ledgerId,
                chainBlocks = chainStore.readBlocks(ledgerId),
                chainVerification = chainStore.verify(ledgerId),
            )
        }
    }

    fun refreshSelectedLedger() {
        val ledger = currentLedger() ?: return
        scope.launch {
            _state.update { it.copy(isBusy = true) }
            val transport = transportFor(ledger)
            val syncResult = transport.syncChain(ledger)
            syncResult.onSuccess { raw ->
                if (raw.isNotBlank()) chainStore.writeRaw(ledger.id, raw)
            }
            val pendingResult = transport.fetchPendingApprovals(ledger)
            _state.update { current ->
                current.copy(
                    isBusy = false,
                    chainBlocks = chainStore.readBlocks(ledger.id),
                    chainVerification = chainStore.verify(ledger.id),
                    pendingApprovals = pendingResult.getOrDefault(current.pendingApprovals),
                    statusBanner = syncResult.exceptionOrNull()?.message ?: "Synced ${ledger.label}",
                )
            }
        }
    }

    fun triggerSimulatedApproval(kind: ApprovalKind = ApprovalKind.TWO_FACTOR) {
        val demoLedger = _state.value.ledgers.firstOrNull { it.transportKind == LedgerTransportKind.DEMO }
            ?: defaultDemoLedger()
        val created = demoTransport.enqueueSimulatedApproval(demoLedger, kind)
        _state.update { current ->
            current.copy(
                pendingApprovals = listOf(created) + current.pendingApprovals,
                statusBanner = "Simulated ${if (kind == ApprovalKind.BLOCK_ALERT) "audit alert" else "approval request"} queued",
            )
        }
    }

    fun submitDecision(approval: PendingApproval, decision: ApprovalDecision) {
        val ledger = _state.value.ledgers.firstOrNull { it.id == approval.ledgerId } ?: return
        val identity = _state.value.identity ?: keyManager.getIdentity()
        val canonicalSignPayload = "${approval.requestId}:${decision.wireValue}:${ledger.id}:${Instant.now().epochSecond}"
        val signatureB64 = keyManager.signEd25519Base64(canonicalSignPayload)

        scope.launch {
            _state.update { it.copy(isBusy = true) }
            val result = transportFor(ledger).submitDecision(
                ledger = ledger,
                approval = approval,
                decision = decision,
                signerPubkey = identity.ed25519PublicKeyLabel,
                signatureBase64 = signatureB64,
            )
            if (result.accepted) {
                result.updatedChainYaml?.let { chainStore.writeRaw(ledger.id, it) }
                _state.update { current ->
                    val selectedId = current.selectedLedgerId ?: ledger.id
                    current.copy(
                        isBusy = false,
                        pendingApprovals = current.pendingApprovals.filterNot { it.requestId == approval.requestId },
                        chainBlocks = chainStore.readBlocks(selectedId),
                        chainVerification = chainStore.verify(selectedId),
                        statusBanner = "Recorded ${decision.wireValue.replace('_', ' ')} in verified log",
                    )
                }
            } else {
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        statusBanner = result.errorMessage ?: "Decision rejected (failed closed)",
                    )
                }
            }
        }
    }

    fun ingestQrPayload(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            connectKeyturnWebServer(trimmed)
            return Result.success("Connecting to $trimmed…")
        }
        return runCatching {
        when (val parsed = OtpUriParser.parse(raw)) {
            is ParsedQrPayload.StandardTotp -> {
                val account = OtpAccount(
                    id = UUID.randomUUID().toString(),
                    issuer = parsed.issuer,
                    label = parsed.accountName,
                    secretBase32 = parsed.secretBase32,
                    kind = OtpAccountKind.STANDARD_TOTP,
                    digits = parsed.digits,
                    periodSeconds = parsed.periodSeconds,
                    algorithm = parsed.algorithm,
                )
                addAccount(account)
                "Added ${account.issuer} (${account.label})"
            }

            is ParsedQrPayload.KeyturnRotating -> {
                val account = OtpAccount(
                    id = UUID.randomUUID().toString(),
                    issuer = parsed.issuer,
                    label = parsed.label,
                    secretBase32 = parsed.secretBase32,
                    kind = OtpAccountKind.KEYTURN_ROTATING,
                    periodSeconds = parsed.periodSeconds,
                    epochKey = parsed.epochKey,
                    slot = parsed.slot,
                )
                addAccount(account)
                "Added rotating gate ${account.label}"
            }

            is ParsedQrPayload.NodePairing -> {
                val ledger = PairedLedger(
                    id = "node_${parsed.genesisBlockHash.take(12)}",
                    label = parsed.label,
                    transportKind = LedgerTransportKind.AICOMPUTER_BUNKER,
                    nodePubkeyHex = parsed.nodePubkey,
                    relayWssUrl = parsed.relayWssUrl,
                    directUrl = parsed.directUrl,
                    certSha256 = parsed.certSha256,
                    genesisBlockHash = parsed.genesisBlockHash,
                )
                addLedger(ledger)
                "Paired server ${ledger.label}"
            }
        }
    }.onSuccess { msg ->
        _state.update { it.copy(statusBanner = msg) }
    }.onFailure { err ->
        _state.update { it.copy(statusBanner = err.message ?: "Could not parse QR code") }
    }
    }

    fun connectKeyturnWebServer(rawUrl: String) {
        val baseUrl = rawUrl.trim().trimEnd('/')
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            _state.update { it.copy(statusBanner = "Server URL must start with http:// or https://") }
            return
        }
        val hostLabel = runCatching { java.net.URI(baseUrl).host ?: baseUrl }.getOrDefault(baseUrl)
        val ledger = PairedLedger(
            id = "web_${hostLabel.replace(Regex("[^a-zA-Z0-9._-]"), "_")}",
            label = "Keyturn ($hostLabel)",
            transportKind = LedgerTransportKind.KEYTURN_WEB,
            directUrl = baseUrl,
        )
        addLedger(ledger)

        scope.launch {
            _state.update { it.copy(isBusy = true, statusBanner = "Connecting to $baseUrl…") }
            val lockResult = keyturnWebTransport.createLock(baseUrl, actor = "Android")
            lockResult.onSuccess { ticket ->
                addAccount(
                    OtpAccount(
                        id = "lock_${ticket.lockId}",
                        issuer = "Keyturn ($hostLabel)",
                        label = "Lock ${ticket.lockId.take(8)} · Join ${ticket.joinToken.take(6)}",
                        secretBase32 = ticket.totpSeedB32,
                        kind = OtpAccountKind.KEYTURN_ROTATING,
                        periodSeconds = ticket.stepSeconds,
                        startStep = ticket.startStep,
                        prefixSchedule = ticket.prefixSchedule,
                    ),
                )
            }
            val syncResult = keyturnWebTransport.syncChain(ledger)
            syncResult.onSuccess { raw ->
                if (raw.isNotBlank()) chainStore.writeRaw(ledger.id, raw)
            }
            _state.update { current ->
                current.copy(
                    isBusy = false,
                    chainBlocks = chainStore.readBlocks(ledger.id),
                    chainVerification = chainStore.verify(ledger.id),
                    statusBanner = when {
                        lockResult.isFailure -> "Lock failed: ${lockResult.exceptionOrNull()?.message}"
                        syncResult.isFailure -> "Chain sync failed: ${syncResult.exceptionOrNull()?.message}"
                        else -> "Connected & synced ${ledger.label}"
                    },
                )
            }
        }
    }

    fun addManualAccount(issuer: String, label: String, secretBase32: String): Result<Unit> = runCatching {
        val cleanSecret = secretBase32.trim().uppercase()
        TotpEngine.decodeBase32(cleanSecret)
        val account = OtpAccount(
            id = UUID.randomUUID().toString(),
            issuer = issuer.trim().ifBlank { "Account" },
            label = label.trim().ifBlank { "Default" },
            secretBase32 = cleanSecret,
            kind = OtpAccountKind.STANDARD_TOTP,
        )
        addAccount(account)
        _state.update { it.copy(statusBanner = "Added ${account.issuer}") }
    }.onFailure { err ->
        _state.update { it.copy(statusBanner = err.message ?: "Invalid Base32 secret") }
    }

    fun deleteAccount(accountId: String) {
        val updated = _state.value.accounts.filterNot { it.id == accountId }
        accountStore.save(PersistedAppState(accounts = updated, ledgers = _state.value.ledgers))
        _state.update { it.copy(accounts = updated, statusBanner = "Removed account") }
    }

    fun rawChainForSelectedLedger(): String? =
        _state.value.selectedLedgerId?.let { chainStore.readRaw(it) }

    private fun currentLedger(): PairedLedger? {
        val id = _state.value.selectedLedgerId
        return _state.value.ledgers.firstOrNull { it.id == id } ?: _state.value.ledgers.firstOrNull()
    }

    private fun addAccount(account: OtpAccount) {
        val updated = _state.value.accounts + account
        accountStore.save(PersistedAppState(accounts = updated, ledgers = _state.value.ledgers))
        _state.update { it.copy(accounts = updated) }
    }

    private fun addLedger(ledger: PairedLedger) {
        val updated = _state.value.ledgers.filterNot { it.id == ledger.id } + ledger
        accountStore.save(PersistedAppState(accounts = _state.value.accounts, ledgers = updated))
        _state.update {
            it.copy(
                ledgers = updated,
                selectedLedgerId = ledger.id,
                chainBlocks = chainStore.readBlocks(ledger.id),
                chainVerification = chainStore.verify(ledger.id),
            )
        }
    }

    private fun defaultDemoLedger(): PairedLedger = PairedLedger(
        id = "demo-local",
        label = "Local Demo Node",
        transportKind = LedgerTransportKind.DEMO,
    )

    private fun defaultDemoAccounts(): List<OtpAccount> = listOf(
        OtpAccount(
            id = "demo-packablock",
            issuer = "Packablock Gate",
            label = "aaron@packablock.com",
            secretBase32 = "JBSWY3DPEHPK3PXP",
            kind = OtpAccountKind.STANDARD_TOTP,
        ),
        OtpAccount(
            id = "demo-keyturn-slot",
            issuer = "Keyturn Switchboard",
            label = "Vault 7 · Slot 42",
            secretBase32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
            kind = OtpAccountKind.KEYTURN_ROTATING,
            epochKey = "demo-epoch-key",
            slot = 42,
        ),
    )
}
