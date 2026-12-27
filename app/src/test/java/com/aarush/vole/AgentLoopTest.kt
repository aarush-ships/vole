package com.aarush.vole

import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.engine.*
import com.aarush.vole.tools.KillSwitchService
import com.aarush.vole.tools.RiskClassifier
import com.aarush.vole.tools.ToolExecResult
import com.aarush.vole.tools.ToolRisk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AgentLoopTest {
    @Before
    @After
    fun resetState() {
        KillSwitchService.isKilled.set(false)
        TurboSessionRegistry.revokeAll()
    }

    @Test
    fun canonicalScreenHashIgnoresClockAndStatusBarAndDetectsStall() {
        val nodesA = listOf(
            CanonicalNode("Button", "Send", "send", 900, 2100, 1060, 2240),
            CanonicalNode("TextView", "12:01", "status_bar_clock", 20, 10, 120, 60),
            CanonicalNode("EditText", "Hi Mom", "entry", 40, 2100, 880, 2240)
        )
        val nodesB = listOf(
            CanonicalNode("EditText", "Hi Mom", "entry", 40, 2100, 880, 2240),
            CanonicalNode("TextView", "12:02", "clock", 20, 10, 120, 60),
            CanonicalNode("Button", "Send", "send", 900, 2100, 1060, 2240)
        )
        val hashA = LoopGuard.canonicalScreenHash("com.whatsapp", nodesA)
        val hashB = LoopGuard.canonicalScreenHash("com.whatsapp", nodesB)
        assertEquals(hashA, hashB)

        val guard = LoopGuard()
        assertEquals(StallDecision.Continue, guard.recordAfterMutatingAction(hashA))
        val firstDup = guard.recordAfterMutatingAction(hashA)
        assertTrue(firstDup is StallDecision.RetryWithHint)
        val secondDup = guard.recordAfterMutatingAction(hashA)
        assertEquals(StallDecision.PauseNeedsUser, secondDup)
    }

    @Test
    fun turboSessionGrantAllowsSnapshotAcrossPassesAndRevokesOnKill() {
        val grant = TurboSessionRegistry.grant(roomId = "r1", botId = "b1", nowMs = 1_000L, ttlMs = 60_000L)
        assertTrue(TurboSessionRegistry.isActive("r1", "b1", pass = 1, nowMs = 2_000L))
        assertTrue(TurboSessionRegistry.isActive("r1", "b1", pass = 6, nowMs = 50_000L))
        assertFalse(TurboSessionRegistry.isActive("r1", "b1", pass = 7, nowMs = 50_000L))
        assertFalse(TurboSessionRegistry.isActive("r1", "b1", pass = 2, nowMs = 70_000L))

        val snap = PlannedStep("accessibility", "snapshot")
        val inSession = RiskClassifier.classify(
            step = snap,
            mode = PermissionMode.TURBO,
            turboSessionActive = true
        )
        assertEquals(ToolRisk.SAFE, inSession.risk)

        val payTap = PlannedStep("accessibility", "tap", mapOf("label" to "Pay ₹500"))
        assertEquals(
            ToolRisk.CONFIRM,
            RiskClassifier.classify(
                step = payTap,
                mode = PermissionMode.TURBO,
                turboSessionActive = true,
                activePackage = "com.phonepe.app"
            ).risk
        )

        TurboSessionRegistry.revoke(grant.sessionId)
        assertFalse(TurboSessionRegistry.isActive("r1", "b1", pass = 2, nowMs = 5_000L))
    }

    @Test
    fun onApproveExecutesRemainingStepsAndTriggersPassTwo() = runTest {
        val savedContinuations = mutableMapOf<String, PendingRunContinuation>()
        val executed = mutableListOf<String>()
        val followUpsSeen = mutableListOf<String?>()
        val messages = mutableListOf<String>()
        var passCallCount = 0

        val runner = AgentLoopRunner(
            maxNormalPasses = 2,
            maxTurboPasses = 6,
            planTurn = { _, _, followUp, pass ->
                passCallCount++
                followUpsSeen += followUp
                if (pass == 1) {
                    HeavyPlanResponse(
                        reply = "Drafting message",
                        steps = listOf(
                            PlannedStep("intent", "prefill_whatsapp", mapOf("phone" to "919999999999", "text" to "hi")),
                            PlannedStep("intent", "open_app", mapOf("package" to "com.whatsapp"))
                        ),
                        needsFollowUp = true
                    )
                } else {
                    HeavyPlanResponse(
                        reply = "WhatsApp opened and ready.",
                        steps = emptyList(),
                        needsFollowUp = false
                    )
                }
            },
            executeStep = { step, _ ->
                executed += "${step.layer}.${step.tool}"
                ToolExecResult(true, "ok:${step.tool}")
            },
            saveContinuation = { cont -> savedContinuations[cont.roomId] = cont },
            loadContinuation = { roomId -> savedContinuations[roomId] },
            deleteContinuation = { roomId -> savedContinuations.remove(roomId) },
            onMessage = { _, text -> messages += text },
            onStatus = { _, _ -> },
            screenHashProvider = { null }
        )

        val firstOutcome = runner.runTurn(
            roomId = "room1",
            botId = "bot1",
            prompt = "message Mom hi",
            mode = PermissionMode.AUTO_SAFE,
            allowIntents = true,
            allowTermux = false,
            allowAccessibility = true,
            turboSessionActive = false
        )
        assertTrue(firstOutcome is TurnOutcome.PausedForApproval)
        val paused = firstOutcome as TurnOutcome.PausedForApproval
        assertEquals("prefill_whatsapp", paused.pendingStep.tool)
        assertEquals(1, savedContinuations["room1"]?.remainingSteps?.size)
        assertTrue(executed.isEmpty())

        val resumeOutcome = runner.resumeAfterApproval(
            roomId = "room1",
            botId = "bot1",
            approvedStep = paused.pendingStep,
            mode = PermissionMode.AUTO_SAFE,
            allowIntents = true,
            allowTermux = false,
            allowAccessibility = true
        )
        assertEquals(TurnOutcome.Completed, resumeOutcome)
        assertEquals(listOf("intent.prefill_whatsapp", "intent.open_app"), executed)
        assertEquals(2, passCallCount)
        assertNotNull(followUpsSeen[1])
        assertTrue(followUpsSeen[1]!!.contains("ok:prefill_whatsapp"))
        assertTrue(followUpsSeen[1]!!.contains("ok:open_app"))
        assertNull(savedContinuations["room1"])
    }

    @Test
    fun onDenyAbortsContinuationAndPostsSingleStatusChip() = runTest {
        val savedContinuations = mutableMapOf<String, PendingRunContinuation>()
        val statusMessages = mutableListOf<String>()

        val runner = AgentLoopRunner(
            maxNormalPasses = 2,
            maxTurboPasses = 6,
            planTurn = { _, _, _, _ ->
                HeavyPlanResponse(
                    reply = "Trying",
                    steps = listOf(
                        PlannedStep("intent", "prefill_sms", mapOf("phone" to "1234", "text" to "hi")),
                        PlannedStep("intent", "open_app", mapOf("package" to "com.android.mms"))
                    ),
                    needsFollowUp = true
                )
            },
            executeStep = { _, _ -> ToolExecResult(true, "ok") },
            saveContinuation = { savedContinuations[it.roomId] = it },
            loadContinuation = { savedContinuations[it] },
            deleteContinuation = { savedContinuations.remove(it) },
            onMessage = { _, text -> statusMessages += text },
            onStatus = { _, _ -> },
            screenHashProvider = { null }
        )

        runner.runTurn(
            roomId = "room2",
            botId = "bot1",
            prompt = "sms hi",
            mode = PermissionMode.AUTO_SAFE,
            allowIntents = true,
            allowTermux = false,
            allowAccessibility = true,
            turboSessionActive = false
        )
        assertNotNull(savedContinuations["room2"])

        runner.abortOnDeny("room2", "prefill_sms")
        assertNull(savedContinuations["room2"])
        assertEquals(1, statusMessages.size)
        assertTrue(statusMessages[0].contains("Denied", ignoreCase = true))
    }

    @Test
    fun runnerStallBreakerRetriesOnceWithHintThenPausesNeedsUser() = runTest {
        val followUps = mutableListOf<String?>()
        val guardMsgs = mutableListOf<String>()
        val runner = AgentLoopRunner(
            maxNormalPasses = 4,
            maxTurboPasses = 6,
            planTurn = { _, _, followUp, _ ->
                followUps += followUp
                HeavyPlanResponse(
                    reply = "Trying tap",
                    steps = listOf(PlannedStep("accessibility", "tap", mapOf("target" to "Next"))),
                    needsFollowUp = true
                )
            },
            executeStep = { _, _ -> ToolExecResult(true, "tapped") },
            saveContinuation = {},
            loadContinuation = { null },
            deleteContinuation = {},
            onMessage = { _, body -> guardMsgs += body },
            screenHashProvider = { "constant-sha256-hash" }
        )

        val grant = TurboSessionRegistry.grant("room3", "bot1")
        val outcome = runner.runTurn(
            roomId = "room3",
            botId = "bot1",
            prompt = "open next",
            mode = PermissionMode.TURBO,
            allowIntents = true,
            allowTermux = false,
            allowAccessibility = true,
            turboSessionActive = true,
            turboSessionId = grant.sessionId
        )

        assertTrue(outcome is TurnOutcome.PausedNeedsUser)
        assertTrue(followUps.any { it?.contains(LoopGuard.STALL_HINT) == true })
        assertTrue(guardMsgs.any { it.contains("unchanged", ignoreCase = true) })
    }
}
