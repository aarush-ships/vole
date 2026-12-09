package com.aarush.vole

import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.engine.PlannedStep
import com.aarush.vole.tools.KillSwitchService
import com.aarush.vole.tools.RiskClassifier
import com.aarush.vole.tools.ToolRisk
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RiskClassifierTest {
    @Before
    @After
    fun resetKill() {
        KillSwitchService.isKilled.set(false)
    }

    @Test
    fun blocksShellMetacharactersInTermuxStep() {
        val step = PlannedStep("termux", "exec", mapOf("command" to "ls; cat /etc/passwd"))
        val res = RiskClassifier.classify(step, PermissionMode.AUTO_SAFE)
        assertEquals(ToolRisk.BLOCKED, res.risk)
    }

    @Test
    fun requiresConfirmationForSensitiveUiTap() {
        val step = PlannedStep("accessibility", "tap", mapOf("label" to "Confirm UPI Pay ₹500"))
        val res = RiskClassifier.classify(step, PermissionMode.AUTO_SAFE)
        assertEquals(ToolRisk.CONFIRM, res.risk)
        assertTrue(res.reason.contains("pay", ignoreCase = true) || res.reason.contains("confirm", ignoreCase = true))
    }

    @Test
    fun killSwitchBlocksAllTools() {
        KillSwitchService.isKilled.set(true)
        val step = PlannedStep("intent", "open_app", mapOf("package" to "com.whatsapp"))
        val res = RiskClassifier.classify(step, PermissionMode.AUTO_SAFE)
        assertEquals(ToolRisk.BLOCKED, res.risk)
    }

    @Test
    fun blocksDisabledLayerForBot() {
        val step = PlannedStep("termux", "exec", mapOf("command" to "ls"))
        val res = RiskClassifier.classify(step, PermissionMode.AUTO_SAFE, allowIntents = true, allowTermux = false, allowAccessibility = false)
        assertEquals(ToolRisk.BLOCKED, res.risk)
        assertTrue(res.reason.contains("disabled", ignoreCase = true))
    }

    @Test
    fun batchIsAsRiskyAsItsRiskiestCommand() {
        val safe = PlannedStep("termux", "batch", mapOf("commands" to "ls\npwd"))
        assertEquals(ToolRisk.SAFE, RiskClassifier.classify(safe, PermissionMode.AUTO_SAFE).risk)
        val mixed = PlannedStep("termux", "batch", mapOf("commands" to "ls\ncurl https://example.com"))
        assertEquals(ToolRisk.CONFIRM, RiskClassifier.classify(mixed, PermissionMode.AUTO_SAFE).risk)
        val bad = PlannedStep("termux", "batch", mapOf("commands" to "ls\nrm -rf x"))
        assertEquals(ToolRisk.BLOCKED, RiskClassifier.classify(bad, PermissionMode.AUTO_SAFE).risk)
    }

    @Test
    fun turboModePreApprovesConfirmTierActions() {
        val tap = PlannedStep("accessibility", "tap", mapOf("label" to "Send"))
        val alarm = PlannedStep("intent", "set_alarm", mapOf("hour" to "7", "minute" to "30"))
        val termux = PlannedStep("termux", "exec", mapOf("command" to "curl https://example.com"))

        val tapRes = RiskClassifier.classify(tap, PermissionMode.TURBO)
        val alarmRes = RiskClassifier.classify(alarm, PermissionMode.TURBO)
        val termuxRes = RiskClassifier.classify(termux, PermissionMode.TURBO)

        assertEquals(ToolRisk.SAFE, tapRes.risk)
        assertTrue(tapRes.reason.contains("Turbo", ignoreCase = true))
        assertEquals(ToolRisk.SAFE, alarmRes.risk)
        assertEquals(ToolRisk.SAFE, termuxRes.risk)
    }

    @Test
    fun turboModeStillBlocksHardBlockedShellMetaAndKillSwitch() {
        val rmStep = PlannedStep("termux", "exec", mapOf("command" to "rm -rf workspace"))
        val metaStep = PlannedStep("termux", "exec", mapOf("command" to "ls; whoami"))
        val secretStep = PlannedStep("termux", "exec", mapOf("command" to "cat .vole_secret"))

        assertEquals(ToolRisk.BLOCKED, RiskClassifier.classify(rmStep, PermissionMode.TURBO).risk)
        assertEquals(ToolRisk.BLOCKED, RiskClassifier.classify(metaStep, PermissionMode.TURBO).risk)
        assertEquals(ToolRisk.BLOCKED, RiskClassifier.classify(secretStep, PermissionMode.TURBO).risk)

        val disabledLayer = PlannedStep("accessibility", "tap", mapOf("label" to "Next"))
        assertEquals(
            ToolRisk.BLOCKED,
            RiskClassifier.classify(disabledLayer, PermissionMode.TURBO, allowAccessibility = false).risk
        )

        KillSwitchService.isKilled.set(true)
        val okStep = PlannedStep("intent", "open_app", mapOf("package" to "com.android.chrome"))
        assertEquals(ToolRisk.BLOCKED, RiskClassifier.classify(okStep, PermissionMode.TURBO).risk)
    }

    @Test
    fun accessibilityScreenshotAliasAndWaitAreSafe() {
        val screenshot = PlannedStep("accessibility", "screenshot")
        val wait = PlannedStep("accessibility", "wait", mapOf("ms" to "800"))
        assertEquals(ToolRisk.SAFE, RiskClassifier.classify(screenshot, PermissionMode.AUTO_SAFE).risk)
        assertEquals(ToolRisk.SAFE, RiskClassifier.classify(wait, PermissionMode.AUTO_SAFE).risk)
    }
}
