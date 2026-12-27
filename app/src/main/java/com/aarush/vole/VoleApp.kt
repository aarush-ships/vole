package com.aarush.vole

import android.app.Application
import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.data.db.RoomEntity
import com.aarush.vole.data.db.RoutineEntity
import com.aarush.vole.data.db.VoleDatabase
import com.aarush.vole.data.security.VaultStore
import com.aarush.vole.engine.LlmClients
import com.aarush.vole.engine.QuotaGovernor
import com.aarush.vole.engine.RoutineScheduler
import com.aarush.vole.engine.VoiceTranscriber
import com.aarush.vole.tools.AndroidIntentTools
import com.aarush.vole.tools.TermuxBridgeClient
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class VoleApp : Application() {
    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )

    val db: VoleDatabase by lazy { VoleDatabase.get(this) }
    val vault: VaultStore by lazy { VaultStore(this) }
    val governor: QuotaGovernor by lazy { QuotaGovernor() }
    val llm: LlmClients by lazy { LlmClients() }
    val keyValidator: com.aarush.vole.engine.ProviderKeyValidator by lazy {
        com.aarush.vole.engine.ProviderKeyValidator(
            llm.http.newBuilder()
                .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .build()
        )
    }
    val intentTools: AndroidIntentTools by lazy { AndroidIntentTools(this) }
    val termux: TermuxBridgeClient by lazy { TermuxBridgeClient({ vault.termuxPort }, { vault.termuxSecret }) }
    val voice: VoiceTranscriber by lazy { VoiceTranscriber(this, llm.http) }

    override fun onCreate() {
        super.onCreate()
        appScope.launch { seedDefaultRoster() }
    }

    private suspend fun seedDefaultRoster() {
        val dao = db.dao()
        val existingBots = dao.observeBots().first()
        existingBots.forEach { bot ->
            val migrated = LlmClients.normalizeModelId(bot.provider, bot.modelId)
            if (migrated != bot.modelId) {
                dao.upsertBot(bot.copy(modelId = migrated))
            }
        }

        if (!vault.hasSeededDefaults) {
            if (existingBots.isEmpty()) {
                val defaults = listOf(
                    BotEntity(
                        id = "bot_shell",
                        name = "Burrow",
                        handle = "burrow",
                        roleTag = "Termux Dev & Shell",
                        systemPrompt = "Pragmatic Linux/Termux engineer. Batch read-only checks into one /v1/batch call whenever possible.",
                        provider = ProviderKind.GEMINI_FREE,
                        modelId = "gemini-3.5-flash-lite",
                        permissionMode = PermissionMode.AUTO_SAFE,
                        allowIntents = true,
                        allowTermux = true,
                        allowAccessibility = false
                    ),
                    BotEntity(
                        id = "bot_pilot",
                        name = "Pilot",
                        handle = "pilot",
                        roleTag = "Phone UI & Intents",
                        systemPrompt = "Fast Android phone operator. Prefer Layer 1 Intents before touching Accessibility UI automation.",
                        provider = ProviderKind.GEMINI_FREE,
                        modelId = "gemini-3.5-flash-lite",
                        permissionMode = PermissionMode.ASK_ALWAYS,
                        allowIntents = true,
                        allowTermux = false,
                        allowAccessibility = true
                    ),
                    BotEntity(
                        id = "bot_scout",
                        name = "Scout",
                        handle = "scout",
                        roleTag = "Deep Analyst",
                        systemPrompt = "High-signal researcher running on OpenRouter free tier. Answer thoroughly in one heavy request.",
                        provider = ProviderKind.OPENROUTER_FREE,
                        modelId = "openrouter/free",
                        permissionMode = PermissionMode.READ_ONLY,
                        allowIntents = true,
                        allowTermux = true,
                        allowAccessibility = false
                    )
                )
                defaults.forEach { dao.upsertBot(it) }
            }

            val existingGroups = dao.observeRooms().first().filter { it.isGroup }
            if (existingGroups.isEmpty()) {
                dao.upsertRoom(
                    RoomEntity(
                        id = "room_core_squad",
                        title = "Core Squad",
                        isGroup = true,
                        memberBotIdsCsv = "bot_shell,bot_pilot,bot_scout",
                        lastPreview = "Use @burrow, @pilot, @scout or @all"
                    )
                )
            }

            val existingRoutines = dao.observeRoutines().first()
            if (existingRoutines.isEmpty()) {
                dao.upsertRoutine(
                    RoutineEntity(
                        id = "routine_morning_digest",
                        botId = "bot_shell",
                        title = "Morning Termux & Repo Digest",
                        prompt = "Check battery, disk space, and git status in ~/.vole/workspace and summarize in 3 bullets.",
                        intervalHours = 24L,
                        enabled = false
                    )
                )
            }
            vault.hasSeededDefaults = true
        }

        RoutineScheduler.sync(this, dao.enabledRoutines())
    }
}
