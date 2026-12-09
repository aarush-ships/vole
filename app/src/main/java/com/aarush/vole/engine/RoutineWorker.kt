package com.aarush.vole.engine

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.aarush.vole.data.db.MessageEntity
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.data.db.QuotaLedgerEntity
import com.aarush.vole.data.db.VoleDatabase
import com.aarush.vole.data.security.VaultStore
import com.aarush.vole.tools.KillSwitchService
import java.time.LocalDate

/**
 * Runs scheduled routines in WorkManager using strictly 1 heavy request per trigger.
 * Respects KillSwitchService and never auto-executes CONFIRM-tier actions in the background.
 */
class RoutineWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (KillSwitchService.isKilled.get()) return Result.success()

        val db = VoleDatabase.get(applicationContext)
        val dao = db.dao()
        val vault = VaultStore(applicationContext)
        val governor = QuotaGovernor()
        val clients = LlmClients()
        val routines = dao.enabledRoutines()
        if (routines.isEmpty()) return Result.success()

        val dayKey = LocalDate.now().toString()
        val minuteBucket = System.currentTimeMillis() / 60_000L

        for (routine in routines) {
            val bot = dao.getBot(routine.botId) ?: continue
            val orToday = dao.countDailyRequests(ProviderKind.OPENROUTER_FREE, dayKey)
            val orMin = dao.countMinuteRequests(ProviderKind.OPENROUTER_FREE, minuteBucket)
            val gemToday = dao.countDailyRequests(ProviderKind.GEMINI_FREE, dayKey)
            val gemMin = dao.countMinuteRequests(ProviderKind.GEMINI_FREE, minuteBucket)

            val route = governor.decideRoute(
                requestedProvider = bot.provider,
                requestedModel = bot.modelId,
                openRouterToday = orToday,
                openRouterMinute = orMin,
                geminiToday = gemToday,
                geminiMinute = gemMin,
                hasGeminiKey = vault.geminiApiKey.isNotBlank(),
                hasOpenRouterKey = vault.openRouterApiKey.isNotBlank()
            )
            if (route !is RouteDecision.Proceed) continue

            val key = if (route.provider == ProviderKind.GEMINI_FREE) vault.geminiApiKey else vault.openRouterApiKey
            val sys = HeavyRequestPlanner.buildSystemInstruction(
                botName = bot.name,
                botPersona = bot.systemPrompt,
                allowIntents = false,
                allowTermux = bot.allowTermux,
                allowAccessibility = false
            )
            val payload = HeavyRequestPlanner.buildHeavyUserPayload(
                userPrompt = "[SCHEDULED DIGEST] ${routine.prompt}",
                recalledFacts = emptyList(),
                recentHistory = emptyList()
            )
            val res = clients.callHeavy(route.provider, route.modelId, key, sys, payload)
            if (res.ok) {
                val plan = HeavyRequestPlanner.parsePlan(res.rawText)
                dao.logQuota(
                    QuotaLedgerEntity(
                        provider = route.provider,
                        modelId = route.modelId,
                        dayKey = dayKey,
                        minuteBucket = minuteBucket,
                        stepsCoalesced = plan.steps.size.coerceAtLeast(1),
                        estPromptTokens = payload.length / 4
                    )
                )
                dao.insertMessage(
                    MessageEntity(
                        roomId = "dm_${bot.id}",
                        senderId = bot.id,
                        senderName = bot.name,
                        isUser = false,
                        body = plan.reply,
                        planJson = res.rawText,
                        requestCostUnits = 1
                    )
                )
            }
        }
        return Result.success()
    }
}
