package com.packablock.keyturn.ui

import com.packablock.keyturn.core.multikey.MultiKeyEventState
import com.packablock.keyturn.core.multikey.MultiKeyReducer
import com.packablock.keyturn.core.multikey.ReduceOptions
import com.packablock.keyturn.core.notifications.ChainNotificationEvent
import com.packablock.keyturn.core.notifications.ChainNotificationRuleEvaluator
import com.packablock.keyturn.core.notifications.RuleCursorState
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
    val multiKeyEvents: List<MultiKeyEventState> = emptyList(),
    val chainBlocks: List<YamlChainBlock> = emptyList(),
    val chainVerification: YamlChainVerification = YamlChainVerification(true, 0, null),
    val enabledRuleIds: Set<String> = setOf(
        "notify-agent-birth",
        "notify-acl-widened",
        "notify-multikey-commit",
    ),
    val recentRuleAlerts: List<ChainNotificationEvent> = emptyList(),
    val liveSyncActive: Boolean = false,
    val pendingTabNavigation: Int? = null,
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
    private val onChainNotification: (ChainNotificationEvent) -> Unit = {},
    private val onApprovalNotification: (PendingApproval) -> Unit = {},
    private val onMultiKeyNotification: (MultiKeyEventState) -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val _state = MutableStateFlow(KeyturnUiState())
    val state: StateFlow<KeyturnUiState> = _state.asStateFlow()

    private var persistedCache: PersistedAppState
    private val notifiedApprovalIds = HashSet<String>()
    private val notifiedMultiKeyIds = HashSet<String>()

    init {
        val identity = keyManager.getIdentity()
        val persisted = accountStore.load()
        val ledgers = persisted.ledgers.ifEmpty { listOf(defaultDemoLedger()) }
        val accounts = persisted.accounts
        persistedCache = persisted.copy(accounts = accounts, ledgers = ledgers)
        if (persisted.ledgers.isEmpty()) {
            accountStore.save(persistedCache)
        }

        val selectedId = ledgers.firstOrNull()?.id
        ledgers.filter { it.transportKind == LedgerTransportKind.DEMO }.forEach {
            demoTransport.seedDemoChainIfEmpty(it)
        }
        val initialBlocks = selectedId?.let { chainStore.readBlocks(it) }.orEmpty()
        val initialVerification = selectedId?.let { chainStore.verify(it) }
            ?: YamlChainVerification(true, 0, null)
        val nowMs = Instant.now().toEpochMilli()

        _state.value = KeyturnUiState(
            nowEpochSec = nowMs / 1000L,
            identity = identity,
            accounts = accounts,
            ledgers = ledgers,
            selectedLedgerId = selectedId,
            chainBlocks = initialBlocks,
            chainVerification = initialVerification,
            multiKeyEvents = activeMultiKeyEvents(initialBlocks, nowMs),
            enabledRuleIds = persistedCache.enabledRuleIds,
            liveSyncActive = ledgers.firstOrNull { it.id == selectedId }?.let {
                it.transportKind != LedgerTransportKind.DEMO && !it.directUrl.isNullOrBlank()
            } == true,
        )
        startTicker()
        startForegroundPollLoop()
    }

    private fun startTicker() {
        scope.launch {
            while (isActive) {
                delay(1_000L)
                val nowMs = Instant.now().toEpochMilli()
                val nowSec = nowMs / 1000L
                _state.update { current ->
                    current.copy(
                        nowEpochSec = nowSec,
                        pendingApprovals = current.pendingApprovals.filterNot { it.isExpired(nowSec) },
                        multiKeyEvents = activeMultiKeyEvents(current.chainBlocks, nowMs),
                    )
                }
            }
        }
    }

    private fun startForegroundPollLoop() {
        scope.launch {
            while (isActive) {
                delay(4_000L)
                val ledger = currentLedger() ?: continue
                if (ledger.transportKind == LedgerTransportKind.DEMO || ledger.directUrl.isNullOrBlank()) {
                    continue
                }
                if (_state.value.isBusy) continue
                syncLedgerInternal(ledger, showStatusBanner = false)
            }
        }
    }

    private fun transportFor(ledger: PairedLedger): LedgerSyncTransport = when (ledger.transportKind) {
        LedgerTransportKind.DEMO -> demoTransport
        LedgerTransportKind.AICOMPUTER_BUNKER -> bunkerTransport
        LedgerTransportKind.KEYTURN_WEB -> keyturnWebTransport
    }

    fun clearTabNavigation() {
        _state.update { it.copy(pendingTabNavigation = null) }
    }

    fun clearBanner() {
        _state.update { it.copy(statusBanner = null) }
    }

    fun selectLedger(ledgerId: String) {
        val ledger = _state.value.ledgers.firstOrNull { it.id == ledgerId }
        val blocks = chainStore.readBlocks(ledgerId)
        val verification = chainStore.verify(ledgerId)
        val nowMs = Instant.now().toEpochMilli()
        _state.update {
            it.copy(
                selectedLedgerId = ledgerId,
                chainBlocks = blocks,
                chainVerification = verification,
                multiKeyEvents = activeMultiKeyEvents(blocks, nowMs),
                liveSyncActive = ledger != null &&
                    ledger.transportKind != LedgerTransportKind.DEMO &&
                    !ledger.directUrl.isNullOrBlank(),
            )
        }
        if (ledger != null && ledger.transportKind != LedgerTransportKind.DEMO && !ledger.directUrl.isNullOrBlank()) {
            scope.launch { syncLedgerInternal(ledger, showStatusBanner = false) }
        }
    }

    fun refreshSelectedLedger() {
        val ledger = currentLedger() ?: return
        scope.launch {
            syncLedgerInternal(ledger, showStatusBanner = true)
        }
    }

    private suspend fun syncLedgerInternal(ledger: PairedLedger, showStatusBanner: Boolean) {
        if (showStatusBanner) {
            _state.update { it.copy(isBusy = true) }
        }
        val transport = transportFor(ledger)
        val syncResult = transport.syncChain(ledger)
        syncResult.onSuccess { raw ->
            if (raw.isNotBlank()) chainStore.writeRaw(ledger.id, raw)
        }
        val pendingResult = transport.fetchPendingApprovals(ledger)
        val blocks = chainStore.readBlocks(ledger.id)
        val verification = chainStore.verify(ledger.id)
        val nowMs = Instant.now().toEpochMilli()
        val nowSec = nowMs / 1000L

        val matchedAlerts = if (verification.valid && blocks.isNotEmpty()) {
            evaluateRulesForLedger(ledger, blocks)
        } else {
            emptyList()
        }

        val activeIgnored = persistedCache.ignoredFingerprints.filterValues { it > nowSec }
        val filteredPending = pendingResult.getOrNull()?.filter { ap ->
            !ap.isExpired(nowSec) && !activeIgnored.containsKey(ignoreKey(ap))
        }
        val activeMultiKeys = activeMultiKeyEvents(blocks, nowMs)

        // Fire Android system notifications once for newly discovered remote approvals and multi-key events.
        if (ledger.transportKind != LedgerTransportKind.DEMO) {
            filteredPending.orEmpty().forEach { ap ->
                if (notifiedApprovalIds.add(ap.requestId)) {
                    onApprovalNotification(ap)
                }
            }
            val tipIndex = blocks.lastOrNull()?.index ?: 0
            activeMultiKeys.forEach { ev ->
                val firstTurnIdx = ev.validTurns.minOfOrNull { it.blockIndex }
                val dtlExceeded = firstTurnIdx != null &&
                    ev.distanceToLiveBlocks > 0 &&
                    (tipIndex - firstTurnIdx) >= ev.distanceToLiveBlocks
                if (!dtlExceeded && notifiedMultiKeyIds.add(ev.eventId)) {
                    onMultiKeyNotification(ev)
                }
            }
        }

        _state.update { current ->
            if (current.selectedLedgerId != ledger.id && !showStatusBanner) {
                return@update current
            }
            val mergedPending = if (filteredPending != null) {
                val otherLedgers = current.pendingApprovals.filterNot { it.ledgerId == ledger.id }
                (filteredPending + otherLedgers).filterNot { it.isExpired(nowSec) }
            } else {
                current.pendingApprovals
            }
            current.copy(
                isBusy = false,
                chainBlocks = blocks,
                chainVerification = verification,
                multiKeyEvents = activeMultiKeys,
                pendingApprovals = mergedPending,
                recentRuleAlerts = (matchedAlerts + current.recentRuleAlerts).take(20),
                statusBanner = if (showStatusBanner) {
                    syncResult.exceptionOrNull()?.message ?: "Synced ${ledger.label}"
                } else {
                    current.statusBanner
                },
            )
        }
    }

    private fun evaluateRulesForLedger(
        ledger: PairedLedger,
        blocks: List<YamlChainBlock>,
    ): List<ChainNotificationEvent> {
        val isBackfill = !persistedCache.ruleCursors.containsKey(ledger.id)
        val activeRules = ChainNotificationRuleEvaluator.defaultRules()
            .map { it.copy(enabled = it.id in persistedCache.enabledRuleIds) }
        val eval = ChainNotificationRuleEvaluator.evaluate(
            ledgerId = ledger.id,
            ledgerLabel = ledger.label,
            blocks = blocks,
            rules = activeRules,
            state = RuleCursorState(
                lastEvaluatedBlockIndex = persistedCache.ruleCursors[ledger.id] ?: -1,
                seenKeys = persistedCache.seenRuleKeys,
            ),
            isInitialBackfill = isBackfill,
        )
        val nextCursors = persistedCache.ruleCursors + (ledger.id to eval.nextState.lastEvaluatedBlockIndex)
        persistedCache = persistedCache.copy(
            ruleCursors = nextCursors,
            seenRuleKeys = eval.nextState.seenKeys,
        )
        accountStore.save(persistedCache)
        for (event in eval.notifications) {
            onChainNotification(event)
        }
        return eval.notifications
    }

    fun toggleNotificationRule(ruleId: String) {
        val updated = if (ruleId in persistedCache.enabledRuleIds) {
            persistedCache.enabledRuleIds - ruleId
        } else {
            persistedCache.enabledRuleIds + ruleId
        }
        persistedCache = persistedCache.copy(enabledRuleIds = updated)
        accountStore.save(persistedCache)
        _state.update { it.copy(enabledRuleIds = updated) }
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

    fun triggerSimulatedMultiKeyUnlock() {
        val demoLedger = _state.value.ledgers.firstOrNull { it.transportKind == LedgerTransportKind.DEMO }
            ?: defaultDemoLedger()
        demoTransport.enqueueSimulatedMultiKeyUnlock(demoLedger)
        val blocks = chainStore.readBlocks(demoLedger.id)
        val nowMs = Instant.now().toEpochMilli()
        _state.update { current ->
            current.copy(
                selectedLedgerId = demoLedger.id,
                chainBlocks = blocks,
                chainVerification = chainStore.verify(demoLedger.id),
                multiKeyEvents = activeMultiKeyEvents(blocks, nowMs),
                statusBanner = "Simulated 2-of-2 timed unlock queued (1 of 2 ready)",
            )
        }
    }

    fun ignoreApproval(approval: PendingApproval) {
        val expiresAt = Instant.now().epochSecond + 600L
        val updatedIgnored = persistedCache.ignoredFingerprints + (ignoreKey(approval) to expiresAt)
        persistedCache = persistedCache.copy(ignoredFingerprints = updatedIgnored)
        accountStore.save(persistedCache)
        _state.update { current ->
            current.copy(
                pendingApprovals = current.pendingApprovals.filterNot { it.requestId == approval.requestId },
                statusBanner = "Ignored for 10 min (fails closed without audit log entry)",
            )
        }
    }

    fun submitDecision(approval: PendingApproval, decision: ApprovalDecision) {
        val ledger = _state.value.ledgers.firstOrNull { it.id == approval.ledgerId } ?: return
        val identity = _state.value.identity ?: keyManager.getIdentity()
        val decidedAt = Instant.now().epochSecond
        val canonicalSignPayload = "${approval.requestId}:${decision.wireValue}:${ledger.id}:$decidedAt"
        val signatureB64 = keyManager.signEd25519Base64(canonicalSignPayload)

        scope.launch {
            _state.update { it.copy(isBusy = true) }
            val result = transportFor(ledger).submitDecision(
                ledger = ledger,
                approval = approval,
                decision = decision,
                signerPubkey = identity.ed25519PublicKeyLabel,
                signatureBase64 = signatureB64,
                decidedAtEpochSec = decidedAt,
            )
            if (result.accepted) {
                result.updatedChainYaml?.let { chainStore.writeRaw(ledger.id, it) }
                val selectedId = _state.value.selectedLedgerId ?: ledger.id
                val blocks = chainStore.readBlocks(selectedId)
                val nowMs = Instant.now().toEpochMilli()
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        pendingApprovals = current.pendingApprovals.filterNot { it.requestId == approval.requestId },
                        chainBlocks = blocks,
                        chainVerification = chainStore.verify(selectedId),
                        multiKeyEvents = activeMultiKeyEvents(blocks, nowMs),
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

    fun submitMultiKeyTurn(event: MultiKeyEventState, choice: String) {
        val ledger = currentLedger() ?: return
        val nowMs = Instant.now().toEpochMilli()
        if (event.expiresAtMs > 0L && nowMs > event.expiresAtMs) {
            _state.update { it.copy(statusBanner = "Timed lock expired before turn could be submitted") }
            return
        }
        val identity = _state.value.identity ?: keyManager.getIdentity()
        val clientId = "mobile-${identity.nostrPubkeyHex.take(8)}"
        val otpStep = (nowMs / 1000L) / 30L
        val firstAccount = _state.value.accounts.firstOrNull()
        val otpCode = if (firstAccount != null) {
            runCatching {
                TotpEngine.totpCode(
                    secret = TotpEngine.decodeBase32(firstAccount.secretBase32),
                    step = otpStep,
                    digits = firstAccount.digits,
                    algorithm = firstAccount.algorithm,
                )
            }.getOrDefault("000000")
        } else {
            "000000"
        }
        val proof = MultiKeyReducer.computeProofSha256(
            topic = event.topic,
            eventId = event.eventId,
            clientId = clientId,
            choice = choice,
            otpStep = otpStep,
            otpCode = otpCode,
        )

        scope.launch {
            _state.update { it.copy(isBusy = true) }
            val result = transportFor(ledger).submitMultiKeyTurn(
                ledger = ledger,
                topic = event.topic,
                eventId = event.eventId,
                clientId = clientId,
                choice = choice,
                proofSha256 = proof,
            )
            if (result.accepted) {
                result.updatedChainYaml?.let { chainStore.writeRaw(ledger.id, it) }
                val blocks = chainStore.readBlocks(ledger.id)
                val verification = chainStore.verify(ledger.id)
                val matched = if (verification.valid) evaluateRulesForLedger(ledger, blocks) else emptyList()
                val updatedNowMs = Instant.now().toEpochMilli()
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        chainBlocks = blocks,
                        chainVerification = verification,
                        multiKeyEvents = activeMultiKeyEvents(blocks, updatedNowMs),
                        recentRuleAlerts = (matched + current.recentRuleAlerts).take(20),
                        statusBanner = if (result.committed) {
                            "Quorum committed: ${event.topic} ($choice)"
                        } else {
                            "Key turn recorded for ${event.topic}"
                        },
                    )
                }
            } else {
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        statusBanner = result.errorMessage ?: "Multi-key turn rejected (failed closed)",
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
                    scope.launch {
                        val pairRes = bunkerTransport.pairNode(ledger, parsed.pairingNonce)
                        if (pairRes.isSuccess) {
                            _state.update {
                                it.copy(
                                    statusBanner = "Paired ${ledger.label}",
                                    pendingTabNavigation = 2,
                                )
                            }
                            syncLedgerInternal(ledger, showStatusBanner = false)
                        } else {
                            _state.update { it.copy(statusBanner = pairRes.exceptionOrNull()?.message ?: "Pairing failed") }
                        }
                    }
                    "Pairing ${ledger.label}…"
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
            val pending = keyturnWebTransport.fetchPendingApprovals(ledger).getOrDefault(emptyList())
            val blocks = chainStore.readBlocks(ledger.id)
            val verification = chainStore.verify(ledger.id)
            if (verification.valid && blocks.isNotEmpty()) {
                evaluateRulesForLedger(ledger, blocks)
            }
            val nowMs = Instant.now().toEpochMilli()
            _state.update { current ->
                current.copy(
                    isBusy = false,
                    chainBlocks = blocks,
                    chainVerification = verification,
                    multiKeyEvents = activeMultiKeyEvents(blocks, nowMs),
                    pendingApprovals = (pending + current.pendingApprovals.filterNot { it.ledgerId == ledger.id }),
                    liveSyncActive = true,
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
        persistedCache = persistedCache.copy(accounts = updated)
        accountStore.save(persistedCache)
        _state.update { it.copy(accounts = updated, statusBanner = "Removed verification code") }
    }

    fun deleteLedger(ledgerId: String) {
        val removed = _state.value.ledgers.firstOrNull { it.id == ledgerId } ?: return
        chainStore.deleteLedger(ledgerId)
        val remaining = _state.value.ledgers.filterNot { it.id == ledgerId }
        val updatedLedgers = remaining.ifEmpty {
            val demo = defaultDemoLedger()
            demoTransport.seedDemoChainIfEmpty(demo)
            listOf(demo)
        }
        val nextSelectedId = if (_state.value.selectedLedgerId == ledgerId) {
            updatedLedgers.firstOrNull()?.id
        } else {
            _state.value.selectedLedgerId
        }
        val nextLedger = updatedLedgers.firstOrNull { it.id == nextSelectedId }
        val updatedCursors = persistedCache.ruleCursors - ledgerId
        val updatedIgnored = persistedCache.ignoredFingerprints.filterKeys { !it.startsWith("$ledgerId::") }
        persistedCache = persistedCache.copy(
            ledgers = updatedLedgers,
            ruleCursors = updatedCursors,
            ignoredFingerprints = updatedIgnored,
        )
        accountStore.save(persistedCache)

        val blocks = nextSelectedId?.let { chainStore.readBlocks(it) }.orEmpty()
        val verification = nextSelectedId?.let { chainStore.verify(it) }
            ?: YamlChainVerification(true, 0, null)
        val nowMs = Instant.now().toEpochMilli()
        _state.update { current ->
            current.copy(
                ledgers = updatedLedgers,
                selectedLedgerId = nextSelectedId,
                chainBlocks = blocks,
                chainVerification = verification,
                multiKeyEvents = activeMultiKeyEvents(blocks, nowMs),
                pendingApprovals = current.pendingApprovals.filterNot { it.ledgerId == ledgerId },
                liveSyncActive = nextLedger != null &&
                    nextLedger.transportKind != LedgerTransportKind.DEMO &&
                    !nextLedger.directUrl.isNullOrBlank(),
                statusBanner = "Removed ${removed.label}",
            )
        }
    }

    fun clearIgnoredCooldowns() {
        persistedCache = persistedCache.copy(ignoredFingerprints = emptyMap())
        accountStore.save(persistedCache)
        _state.update { it.copy(statusBanner = "Cleared ignored approval cooldowns") }
    }

    fun resetAllData() {
        chainStore.clearAll()
        notifiedApprovalIds.clear()
        notifiedMultiKeyIds.clear()
        val demo = defaultDemoLedger()
        demoTransport.seedDemoChainIfEmpty(demo)
        val accounts = emptyList<OtpAccount>()
        val ledgers = listOf(demo)
        persistedCache = PersistedAppState(accounts = accounts, ledgers = ledgers)
        accountStore.save(persistedCache)
        val blocks = chainStore.readBlocks(demo.id)
        val nowMs = Instant.now().toEpochMilli()
        _state.update {
            it.copy(
                accounts = accounts,
                ledgers = ledgers,
                selectedLedgerId = demo.id,
                pendingApprovals = emptyList(),
                multiKeyEvents = activeMultiKeyEvents(blocks, nowMs),
                chainBlocks = blocks,
                chainVerification = chainStore.verify(demo.id),
                enabledRuleIds = persistedCache.enabledRuleIds,
                recentRuleAlerts = emptyList(),
                liveSyncActive = false,
                statusBanner = "Reset all codes, servers, and cached logs",
            )
        }
    }

    fun rawChainForSelectedLedger(): String? =
        _state.value.selectedLedgerId?.let { chainStore.readRaw(it) }

    private fun activeMultiKeyEvents(blocks: List<YamlChainBlock>, nowMs: Long): List<MultiKeyEventState> {
        if (blocks.isEmpty()) return emptyList()
        return runCatching {
            MultiKeyReducer.reduceBlocks(blocks, ReduceOptions(nowMs = nowMs))
                .events.values
                .filter { it.status == "open" || it.status == "awaiting_keys" }
                .sortedByDescending { it.expiresAtMs }
        }.getOrDefault(emptyList())
    }

    private fun ignoreKey(approval: PendingApproval): String =
        "${approval.ledgerId}::${approval.policyScope}"

    private fun currentLedger(): PairedLedger? {
        val id = _state.value.selectedLedgerId
        return _state.value.ledgers.firstOrNull { it.id == id } ?: _state.value.ledgers.firstOrNull()
    }

    private fun addAccount(account: OtpAccount) {
        val updated = _state.value.accounts + account
        persistedCache = persistedCache.copy(accounts = updated)
        accountStore.save(persistedCache)
        _state.update { it.copy(accounts = updated) }
    }

    private fun addLedger(ledger: PairedLedger) {
        val updated = _state.value.ledgers.filterNot { it.id == ledger.id } + ledger
        persistedCache = persistedCache.copy(ledgers = updated)
        accountStore.save(persistedCache)
        val blocks = chainStore.readBlocks(ledger.id)
        val nowMs = Instant.now().toEpochMilli()
        _state.update {
            it.copy(
                ledgers = updated,
                selectedLedgerId = ledger.id,
                chainBlocks = blocks,
                chainVerification = chainStore.verify(ledger.id),
                multiKeyEvents = activeMultiKeyEvents(blocks, nowMs),
                liveSyncActive = ledger.transportKind != LedgerTransportKind.DEMO && !ledger.directUrl.isNullOrBlank(),
            )
        }
    }

    private fun defaultDemoLedger(): PairedLedger = PairedLedger(
        id = "demo-local",
        label = "Local Demo Node",
        transportKind = LedgerTransportKind.DEMO,
    )
}
