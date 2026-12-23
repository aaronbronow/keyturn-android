package com.packablock.keyturn.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CopyGuardrailTest {

    private val bannedTerms = listOf("sovereign", "crypto", "blockchain")

    @Test
    fun noBannedTermsInUiSourcesOrStrings() {
        val projectRoot = File(System.getProperty("user.dir") ?: ".")
        val targets = listOf(
            File(projectRoot, "src/main/res/values/strings.xml"),
            File(projectRoot, "src/main/java/com/packablock/keyturn/ui"),
        )
        val violations = mutableListOf<String>()
        for (target in targets) {
            if (!target.exists()) continue
            val files = if (target.isDirectory) {
                target.walkTopDown().filter { it.isFile }.toList()
            } else {
                listOf(target)
            }
            for (file in files) {
                val content = file.readText(Charsets.UTF_8).lowercase()
                for (term in bannedTerms) {
                    if (content.contains(term)) {
                        violations.add("${file.name} contains banned term '$term'")
                    }
                }
            }
        }
        assertTrue("Copy guardrail violations: $violations", violations.isEmpty())
    }
}
