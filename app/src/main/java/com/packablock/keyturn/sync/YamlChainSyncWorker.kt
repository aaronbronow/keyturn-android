package com.packablock.keyturn.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.packablock.keyturn.core.notifications.ChainNotificationRuleEvaluator
import com.packablock.keyturn.core.notifications.RuleCursorState
import com.packablock.keyturn.core.security.AndroidKeystoreSeedVault
import com.packablock.keyturn.core.security.DeviceKeyManager
import com.packablock.keyturn.core.yamlchain.YamlChainParser
import com.packablock.keyturn.core.yamlchain.YamlChainStore
import com.packablock.keyturn.data.AccountStore
import com.packablock.keyturn.data.LedgerTransportKind
import com.packablock.keyturn.data.transport.BunkerRelayTransport
import com.packablock.keyturn.data.transport.KeyturnWebTransport
import com.packablock.keyturn.push.KeyturnMessagingService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/**
 * Background WorkManager sync worker matching MULTI-KEY-EVENT-SPEC.md Section 6.2.
 * Serializes per-ledger chain updates via a process-wide mutex, verifies yaml-chain 1.0.0 integrity,
 * and evaluates enabled local notification rules on newly synced blocks.
 */
class YamlChainSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = syncMutex.withLock {
        val accountStore = AccountStore.forContext(applicationContext)
        val chainStore = YamlChainStore(applicationContext.filesDir)
        val keyManager = DeviceKeyManager(AndroidKeystoreSeedVault(applicationContext))
        val bunker = BunkerRelayTransport(keyManager)
        val web = KeyturnWebTransport()

        val persisted = accountStore.load()
        val remoteLedgers = persisted.ledgers.filter { it.transportKind != LedgerTransportKind.DEMO }
        if (remoteLedgers.isEmpty()) return Result.success()

        val cursors = persisted.ruleCursors.toMutableMap()
        val seenKeys = persisted.seenRuleKeys.toMutableSet()
        val activeRules = ChainNotificationRuleEvaluator.defaultRules()
            .map { it.copy(enabled = it.id in persisted.enabledRuleIds) }

        var anyTransientFailure = false

        for (ledger in remoteLedgers) {
            val transport = when (ledger.transportKind) {
                LedgerTransportKind.AICOMPUTER_BUNKER -> bunker
                LedgerTransportKind.KEYTURN_WEB -> web
                LedgerTransportKind.DEMO -> continue
            }

            val syncResult = transport.syncChain(ledger)
            if (syncResult.isFailure) {
                anyTransientFailure = true
                continue
            }

            val raw = syncResult.getOrNull().orEmpty()
            if (raw.isBlank()) continue

            val verification = YamlChainParser.verify(raw)
            if (!verification.valid) {
                // Halt on tampered chain — do not overwrite local verified state or fire spoofed rules.
                continue
            }

            chainStore.writeRaw(ledger.id, raw)
            val blocks = chainStore.readBlocks(ledger.id)
            val isBackfill = !cursors.containsKey(ledger.id)
            val eval = ChainNotificationRuleEvaluator.evaluate(
                ledgerId = ledger.id,
                ledgerLabel = ledger.label,
                blocks = blocks,
                rules = activeRules,
                state = RuleCursorState(
                    lastEvaluatedBlockIndex = cursors[ledger.id] ?: -1,
                    seenKeys = seenKeys,
                ),
                isInitialBackfill = isBackfill,
            )
            cursors[ledger.id] = eval.nextState.lastEvaluatedBlockIndex
            seenKeys.addAll(eval.nextState.seenKeys)

            for (notif in eval.notifications) {
                KeyturnMessagingService.showChainRuleNotification(applicationContext, notif)
            }

            transport.fetchPendingApprovals(ledger).getOrNull().orEmpty().forEach { ap ->
                val dedupeKey = "approval::${ap.requestId}"
                if (dedupeKey !in seenKeys) {
                    seenKeys.add(dedupeKey)
                    KeyturnMessagingService.showPendingApprovalNotification(applicationContext, ap)
                }
            }
        }

        accountStore.save(
            persisted.copy(
                ruleCursors = cursors,
                seenRuleKeys = seenKeys,
            ),
        )

        if (anyTransientFailure) Result.retry() else Result.success()
    }

    companion object {
        private val syncMutex = Mutex()
        private const val PERIODIC_WORK_NAME = "yamlchain_periodic_safety_net"
        private const val KEY_TOPIC = "topic"

        fun enqueueForTopic(context: Context, topic: String) {
            val cleanTopic = topic.ifBlank { "default" }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<YamlChainSyncWorker>()
                .setConstraints(constraints)
                .setInputData(Data.Builder().putString(KEY_TOPIC, cleanTopic).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "yamlchain_sync:$cleanTopic",
                ExistingWorkPolicy.REPLACE,
                req,
            )
        }

        fun schedulePeriodicSafetyNet(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodic = PeriodicWorkRequestBuilder<YamlChainSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodic,
            )
        }
    }
}
