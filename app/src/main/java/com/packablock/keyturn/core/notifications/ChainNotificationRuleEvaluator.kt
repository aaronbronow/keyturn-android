package com.packablock.keyturn.core.notifications

import com.packablock.keyturn.core.yamlchain.YamlChainBlock

data class ChainNotificationRule(
    val id: String,
    val enabled: Boolean = true,
    val ledgers: List<String> = listOf("*"),
    val match: Map<String, Any>,
    val channel: String,
    val titleTemplate: String,
    val bodyTemplate: String,
    val actions: List<String> = listOf("inspect"),
    val cooldownSec: Int = 0,
)

data class ChainNotificationEvent(
    val ruleId: String,
    val ledgerId: String,
    val blockIndex: Int,
    val metaHash: String,
    val channel: String,
    val title: String,
    val body: String,
    val actions: List<String>,
)

data class RuleCursorState(
    val lastEvaluatedBlockIndex: Int = -1,
    val seenKeys: Set<String> = emptySet(),
)

data class RuleEvaluationResult(
    val notifications: List<ChainNotificationEvent>,
    val nextState: RuleCursorState,
)

/**
 * Pure deterministic local yaml-chain notification rule evaluator matching
 * NOTIFICATIONS-SPEC.md Section 4 and keyturn-web/pkg/notifyrules/evaluator.go.
 */
object ChainNotificationRuleEvaluator {
    const val MAX_RENDERED_FIELD_LEN = 140

    private val templateVarRegex = Regex("""\{\{\s*([a-zA-Z0-9_.-]+)\s*\}\}""")

    fun defaultRules(): List<ChainNotificationRule> = listOf(
        ChainNotificationRule(
            id = "notify-agent-birth",
            enabled = true,
            ledgers = listOf("*"),
            match = mapOf("type" to "agent_birth"),
            channel = "otp_prompts",
            titleTemplate = "New agent created: {{display_name}}",
            bodyTemplate = "{{handle}} on {{ledger_label}} (parent: {{parent.id}})",
            actions = listOf("inspect", "suspend_agent"),
        ),
        ChainNotificationRule(
            id = "notify-acl-widened",
            enabled = true,
            ledgers = listOf("*"),
            match = mapOf("type" to "acl_updated"),
            channel = "unlock_quorum",
            titleTemplate = "Permissions updated on {{ledger_label}}",
            bodyTemplate = "{{target_id}} granted {{permissions}}",
            actions = listOf("inspect"),
        ),
        ChainNotificationRule(
            id = "notify-multikey-commit",
            enabled = true,
            ledgers = listOf("*"),
            match = mapOf("type" to "commit", "intent" to "unlock"),
            channel = "aicomputer_status",
            titleTemplate = "Timed lock completed",
            bodyTemplate = "{{topic}} committed by {{actors}}",
            actions = listOf("inspect"),
        ),
    )

    fun evaluate(
        ledgerId: String,
        ledgerLabel: String,
        blocks: List<YamlChainBlock>,
        rules: List<ChainNotificationRule> = defaultRules(),
        state: RuleCursorState = RuleCursorState(),
        isInitialBackfill: Boolean = false,
    ): RuleEvaluationResult {
        val nextSeen = LinkedHashSet(state.seenKeys)
        val tipIndex = blocks.maxOfOrNull { it.index }?.coerceAtLeast(state.lastEvaluatedBlockIndex)
            ?: state.lastEvaluatedBlockIndex

        if (isInitialBackfill) {
            return RuleEvaluationResult(
                notifications = emptyList(),
                nextState = RuleCursorState(
                    lastEvaluatedBlockIndex = tipIndex,
                    seenKeys = nextSeen,
                ),
            )
        }

        val emitted = mutableListOf<ChainNotificationEvent>()
        var maxCursor = state.lastEvaluatedBlockIndex

        for (blk in blocks.sortedBy { it.index }) {
            if (blk.index <= state.lastEvaluatedBlockIndex) continue
            if (blk.index > maxCursor) maxCursor = blk.index

            for (rule in rules) {
                if (!rule.enabled || !ledgerMatches(rule.ledgers, ledgerId)) continue
                if (!matchCriteria(blk.dataFields, rule.match)) continue

                val dedupeKey = "${rule.id}::${blk.metaHash}"
                if (blk.metaHash.isNotEmpty() && dedupeKey in nextSeen) continue
                if (blk.metaHash.isNotEmpty()) nextSeen.add(dedupeKey)

                emitted.add(
                    ChainNotificationEvent(
                        ruleId = rule.id,
                        ledgerId = ledgerId,
                        blockIndex = blk.index,
                        metaHash = blk.metaHash,
                        channel = rule.channel,
                        title = renderTemplate(rule.titleTemplate, blk.dataFields, ledgerLabel),
                        body = renderTemplate(rule.bodyTemplate, blk.dataFields, ledgerLabel),
                        actions = rule.actions,
                    ),
                )
            }
        }

        return RuleEvaluationResult(
            notifications = emitted,
            nextState = RuleCursorState(
                lastEvaluatedBlockIndex = maxCursor,
                seenKeys = nextSeen,
            ),
        )
    }

    private fun ledgerMatches(allowed: List<String>, ledgerId: String): Boolean =
        allowed.isEmpty() || allowed.any { it == "*" || it == ledgerId }

    private fun matchCriteria(data: Map<String, Any?>, criteria: Map<String, Any>): Boolean {
        if (criteria.isEmpty()) return false
        for ((path, expected) in criteria) {
            val lookup = lookupDotPath(data, path) ?: return false
            if (!valueMatches(lookup, expected)) return false
        }
        return true
    }

    private fun valueMatches(actual: Any, expected: Any): Boolean {
        val actStr = scalarString(actual)
        return when (expected) {
            is String -> if (expected.endsWith("*")) {
                actStr.startsWith(expected.removeSuffix("*"))
            } else {
                actStr == expected
            }
            is Iterable<*> -> expected.any { item -> item != null && valueMatches(actual, item) }
            else -> actStr == scalarString(expected)
        }
    }

    private fun lookupDotPath(data: Map<String, Any?>, path: String): Any? {
        var cur: Any? = data
        for (segment in path.split(".")) {
            val map = cur as? Map<*, *> ?: return null
            if (!map.containsKey(segment)) return null
            cur = map[segment]
        }
        return cur
    }

    private fun renderTemplate(tmpl: String, data: Map<String, Any?>, ledgerLabel: String): String {
        val replaced = templateVarRegex.replace(tmpl) { m ->
            val key = m.groupValues[1]
            if (key == "ledger_label") {
                sanitizePlain(ledgerLabel)
            } else {
                val value = lookupDotPath(data, key)
                if (value == null) "" else sanitizePlain(scalarString(value))
            }
        }
        return sanitizePlain(replaced)
    }

    private fun scalarString(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is Iterable<*> -> v.mapNotNull { it?.toString() }.joinToString(", ")
        else -> v.toString()
    }

    private fun sanitizePlain(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            if (Character.isISOControl(ch)) sb.append(' ') else sb.append(ch)
        }
        val clean = sb.toString().trim()
        return if (clean.length > MAX_RENDERED_FIELD_LEN) clean.substring(0, MAX_RENDERED_FIELD_LEN) else clean
    }
}
