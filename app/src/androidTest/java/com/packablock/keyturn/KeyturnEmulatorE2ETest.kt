package com.packablock.keyturn

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.packablock.keyturn.ui.MainActivity
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class KeyturnEmulatorE2ETest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Before
    fun resetAppState() {
        val filesDir = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        File(filesDir, "keyturn_state.enc").delete()
        File(filesDir, "chains").deleteRecursively()
    }

    @Test
    fun codesTabAddOtpViaQrPayloadAndCopy() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("No verification codes yet", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("No verification codes yet", substring = true).assertIsDisplayed()

            composeRule.onNodeWithContentDescription("Scan QR code").performClick()
            composeRule.onNodeWithText("Scan QR Code").assertIsDisplayed()
            composeRule.onNodeWithText("Paste Code").assertIsDisplayed()
            composeRule.onNodeWithText("Enter Code Manually").assertIsDisplayed()
            composeRule.onNodeWithText("Discover on Network").assertIsDisplayed()

            composeRule.onNodeWithText("Paste Code").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Paste otpauth://, keyturn://, or pairing JSON")
                    .fetchSemanticsNodes().isNotEmpty()
            }

            val uri = "otpauth://totp/E2ETest:alice%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=E2ETest"
            composeRule.onNodeWithText("Paste otpauth://, keyturn://, or pairing JSON")
                .performTextReplacement(uri)
            composeRule.onNodeWithText("Add").performClick()

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("E2ETest").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("E2ETest").assertIsDisplayed()
            composeRule.onNodeWithText("alice@example.com").assertIsDisplayed()
        }
    }

    @Test
    fun approvalsDenyAppendsSignedBlockToVerifiedLog() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.onNodeWithText("approvals").performClick()
            composeRule.onNodeWithText("No pending approvals").assertIsDisplayed()

            composeRule.onNodeWithText("Test 2FA Prompt").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Approve secret access").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Approve secret access").assertIsDisplayed()
            composeRule.onNodeWithText("Deny").assertIsDisplayed()
            composeRule.onNodeWithText("Allow").assertIsDisplayed()

            composeRule.onNodeWithText("Deny").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Approve secret access").fetchSemanticsNodes().isEmpty()
            }

            composeRule.onNodeWithText("activity").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Verified audit log · 2 entries").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Verified audit log · 2 entries").assertIsDisplayed()
            composeRule.onNodeWithText("decision=deny", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun blockAlertShowsBanActionAndLogsDecision() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.onNodeWithText("approvals").performClick()
            composeRule.onNodeWithText("Test Audit Alert").performClick()

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("New container enrolled").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("New container enrolled").assertIsDisplayed()
            composeRule.onNodeWithText("Ban Container").assertIsDisplayed()

            composeRule.onNodeWithText("Deny").performClick()
            composeRule.onNodeWithText("activity").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Verified audit log · 2 entries").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Verified audit log · 2 entries").assertIsDisplayed()
        }
    }

    @Test
    fun pairNodeViaQrJsonAddsMultiLedgerChip() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.onNodeWithContentDescription("Scan QR code").performClick()
            composeRule.onNodeWithText("Paste Code").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Paste otpauth://, keyturn://, or pairing JSON")
                    .fetchSemanticsNodes().isNotEmpty()
            }

            val pubkey = "a".repeat(64)
            val pairingJson =
                """{"label":"surf-elitedesk","node_pubkey":"$pubkey","relay_wss_url":"wss://bunker-ai.bronow.net","pairing_nonce":"n1","genesis_block_hash":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}"""
            composeRule.onNodeWithText("Paste otpauth://, keyturn://, or pairing JSON")
                .performTextReplacement(pairingJson)
            composeRule.onNodeWithText("Add").performClick()

            composeRule.onNodeWithText("activity").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("surf-elitedesk").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("surf-elitedesk").performClick()
            composeRule.onNodeWithText("Verified audit log · 0 entries").assertIsDisplayed()
        }
    }

    @Test
    fun multiKeyUnlockCardRendersProgressAndTurnKeyAction() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.onNodeWithText("approvals").performClick()
            composeRule.onNodeWithText("Test 2-of-2 Unlock").performClick()

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Unlock rack-01 timed gate").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Timed Lock · 1 of 2 keys").assertIsDisplayed()
            composeRule.onNodeWithText("Unlock rack-01 timed gate").assertIsDisplayed()
            composeRule.onNodeWithText("Turn Key").assertIsDisplayed()
        }
    }

    @Test
    fun activityTabShowsLocalAlertRulesPanel() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.onNodeWithText("activity").performClick()
            composeRule.onNodeWithContentDescription("Notification rules").performClick()

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Local alert rules").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Local alert rules").assertIsDisplayed()
            composeRule.onNodeWithText("New agent created").assertIsDisplayed()
            composeRule.onNodeWithText("Permissions updated").assertIsDisplayed()
            composeRule.onNodeWithText("Timed lock completed").assertIsDisplayed()
        }
    }

    @Test
    fun settingsTabDeletesEnrolledCode() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.onNodeWithContentDescription("Scan QR code").performClick()
            composeRule.onNodeWithText("Paste Code").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Paste otpauth://, keyturn://, or pairing JSON")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val uri = "otpauth://totp/E2ETest:alice%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=E2ETest"
            composeRule.onNodeWithText("Paste otpauth://, keyturn://, or pairing JSON")
                .performTextReplacement(uri)
            composeRule.onNodeWithText("Add").performClick()

            composeRule.onNodeWithText("settings").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Paired verification codes").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Paired verification codes").assertIsDisplayed()
            composeRule.onNodeWithText("Paired servers & audit logs").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Delete code E2ETest").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("E2ETest").fetchSemanticsNodes().isEmpty()
            }
        }
    }
}
