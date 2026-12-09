package com.aarush.vole.engine

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.aarush.vole.VoleApp
import com.aarush.vole.data.db.MemoryFtsEntity
import com.aarush.vole.data.db.MessageEntity
import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.data.db.QuotaLedgerEntity
import com.aarush.vole.data.db.RoomEntity
import com.aarush.vole.data.db.VoleDatabase
import com.aarush.vole.data.security.VaultStore
import com.aarush.vole.tools.KillSwitchService
import com.aarush.vole.tools.RiskClassifier
import com.aarush.vole.tools.ToolRisk
import java.time.LocalDate

/**
 * Runs scheduled routines in WorkManager using strictly 1 heavy request per trigger.
 * Respects KillSwitchService, intervalHours cooldown, and never auto-executes CONFIRM-tier actions in the background.
 */
class RoutineWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (KillSwitchService.isKilled.get()) return Result.success()

        val app = applicationContext as? VoleApp
        val db = app?.db ?: VoleDatabase.get(applicationContext)
        val dao = db.dao()
        val vault = app?.vault ?: VaultStore(applicationContext)
        val governor = app?.governor ?: QuotaGovernor()
        val clients = app?.llm ?: LlmClients()
        val routines = dao.enabledRoutines()
        if (routines.isEmpty()) return Result.success()

        val dayKey = LocalDate.now().toString()
        val now = System.currentTimeMillis()

        for (routine in routines) {
            if (KillSwitchService.isKilled.get()) break
            val intervalMs = routine.intervalHours.coerceIn(1L, 168L) * 3_600_000L
            if (routine.lastRunAt > 0L && (now - routine.lastRunAt) < intervalMs) continue

            runCatching {
                val bot = dao.getBot(routine.botId) ?: return@runCatching
                // Unattended background routines never inherit Turbo pre-approval.
                val backgroundMode = if (bot.permissionMode == PermissionMode.TURBO) {
                    PermissionMode.AUTO_SAFE
                } else {
                    bot.permissionMode
                }
                val roomId = "dm_${bot.id}"
                if (dao.getRoom(roomId) == null) {
                    dao.upsertRoom(
                        RoomEntity(
                            id = roomId,
                            title = bot.name,
                            isGroup = false,
                            memberBotIdsCsv = bot.id,
                            lastPreview = routine.title,
                            lastMessageAt = now
                        )
                    )
                }

                if (bot.provider == ProviderKind.TERMUX_CLI) {
                    if (app != null && bot.allowTermux) {
                        val step = PlannedStep(layer = "termux", tool = "exec", args = mapOf("command" to routine.prompt))
                        val risk = RiskClassifier.classify(step, backgroundMode, allowIntents = false, allowTermux = true, allowAccessibility = false)
                        if (risk.risk == ToolRisk.SAFE) {
                            val out = app.termux.exec(routine.prompt, approved = false)
                            dao.insertMessage(
                                MessageEntity(
                                    roomId = roomId,
                                    senderId = bot.id,
                                    senderName = bot.name,
                                    isUser = false,
                                    body = "[${routine.title}]\n${out.output.take(4_000)}"
                                )
                            )
                            dao.updateRoomMetadata(roomId, bot.name, routine.title.take(64), System.currentTimeMillis())
                            dao.upsertRoutine(routine.copy(lastRunAt = System.currentTimeMillis()))
                        }
                    }
                    return@runCatching
                }

                val minuteBucket = System.currentTimeMillis() / 60_000L
                val available = vault.availableCloudProviders()
                val dailyCounts = available.associateWith { dao.countDailyRequests(it, dayKey) }
                val minuteCounts = available.associateWith { dao.countMinuteRequests(it, minuteBucket) }
                val route = governor.decideMultiRoute(
                    requestedProvider = bot.provider,
                    requestedModel = bot.modelId,
                    dailyCounts = dailyCounts,
                    minuteCounts = minuteCounts,
                    availableProviders = available
                )
                if (route !is RouteDecision.Proceed) return@runCatching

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
                var activeProvider = route.provider
                var activeModel = route.modelId
                var res = clients.callHeavy(activeProvider, activeModel, vault.keyFor(activeProvider), sys, payload, vault.cloudflareAccountId)
                if (!res.ok) {
                    for (fallback in governor.runtimeFailoverCandidates(activeProvider, available, dailyCounts, minuteCounts)) {
                        val nextModel = QuotaGovernor.defaultModelFor(fallback)
                        val attempt = clients.callHeavy(fallback, nextModel, vault.keyFor(fallback), sys, payload, vault.cloudflareAccountId)
                        if (attempt.ok) {
                            activeProvider = fallback
                            activeModel = nextModel
                            res = attempt
                            break
                        }
                    }
                }
                if (res.ok) {
                    val plan = HeavyRequestPlanner.parsePlan(res.rawText)
                    dao.logQuota(
                        QuotaLedgerEntity(
                            provider = activeProvider,
                            modelId = activeModel,
                            dayKey = dayKey,
                            minuteBucket = minuteBucket,
                            stepsCoalesced = plan.steps.size.coerceAtLeast(1),
                            estPromptTokens = payload.length / 4
                        )
                    )
                    plan.memoryPatch.forEach { fact -> dao.insertMemoryFact(MemoryFtsEntity(bot.id, fact)) }

                    val toolOutputs = mutableListOf<String>()
                    if (app != null && bot.allowTermux) {
                        for (step in plan.steps) {
                            if (step.layer.equals("termux", ignoreCase = true)) {
                                val risk = RiskClassifier.classify(step, backgroundMode, allowIntents = false, allowTermux = true, allowAccessibility = false)
                                if (risk.risk == ToolRisk.SAFE) {
                                    val out = when (step.tool.lowercase()) {
                                        "files_list" -> app.termux.listFiles(step.args["path"].orEmpty())
                                        "batch" -> app.termux.batch(RiskClassifier.batchCommands(step), approved = false)
                                        else -> app.termux.exec(step.args["command"].orEmpty(), approved = false)
                                    }
                                    toolOutputs += "${step.tool}: ${out.output.take(800)}"
                                }
                            }
                        }
                    }
                    val fullBody = buildString {
                        append(plan.reply)
                        if (toolOutputs.isNotEmpty()) {
                            append("\n\n").append(toolOutputs.joinToString("\n"))
                        }
                    }
                    dao.insertMessage(
                        MessageEntity(
                            roomId = roomId,
                            senderId = bot.id,
                            senderName = bot.name,
                            isUser = false,
                            body = fullBody,
                            planJson = res.rawText,
                            requestCostUnits = 1
                        )
                    )
                    dao.updateRoomMetadata(roomId, bot.name, plan.reply.take(64), System.currentTimeMillis())
                    dao.upsertRoutine(routine.copy(lastRunAt = System.currentTimeMillis()))
                }
            }
        }
        return Result.success()
    }
}
