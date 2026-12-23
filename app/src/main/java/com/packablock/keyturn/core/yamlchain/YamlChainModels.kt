package com.packablock.keyturn.core.yamlchain

data class YamlChainBlock(
    val index: Int,
    val rawDataDoc: String,
    val rawMetaDoc: String,
    val dataFields: Map<String, Any?>,
    val metaFields: Map<String, Any?>,
    val timestamp: String,
    val dataHash: String,
    val prevMetaHash: String,
    val metaHash: String,
) {
    val eventType: String
        get() = (dataFields["event"] ?: dataFields["type"] ?: dataFields["action"] ?: "entry").toString()

    val summary: String
        get() {
            val parts = listOfNotNull(
                dataFields["decision"]?.let { "decision=$it" },
                dataFields["request_id"]?.let { "req=$it" },
                dataFields["terminal"]?.let { "terminal=$it" },
                dataFields["topic"]?.let { "topic=$it" },
                dataFields["summary"]?.toString(),
            )
            return if (parts.isNotEmpty()) parts.joinToString(" · ")
            else rawDataDoc.lineSequence().firstOrNull { it.isNotBlank() && !it.trimStart().startsWith("#") }?.trim()
                ?: "Block #$index"
        }
}

data class YamlChainVerification(
    val valid: Boolean,
    val blockCount: Int,
    val headMetaHash: String?,
    val tamperedBlockIndex: Int? = null,
    val tamperedComponent: String? = null,
    val errorMessage: String? = null,
)
