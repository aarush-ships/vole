package com.aarush.vole.data.db

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ProviderKind {
    GEMINI_FREE,
    OPENROUTER_FREE,
    GROQ_FREE,
    MISTRAL_FREE,
    CHUTES_FREE,
    COHERE_FREE,
    CLOUDFLARE_FREE,
    TERMUX_CLI
}
enum class PermissionMode { ASK_ALWAYS, AUTO_SAFE, TURBO, READ_ONLY }
enum class ApprovalStatus { PENDING, APPROVED, DENIED, EXPIRED }

@Entity(tableName = "bots")
data class BotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val handle: String,
    val roleTag: String,
    val systemPrompt: String,
    val provider: ProviderKind,
    val modelId: String,
    val permissionMode: PermissionMode = PermissionMode.AUTO_SAFE,
    val allowIntents: Boolean = true,
    val allowTermux: Boolean = true,
    val allowAccessibility: Boolean = false,
    val memorySummary: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "rooms")
data class RoomEntity(
    @PrimaryKey val id: String,
    val title: String,
    val isGroup: Boolean,
    val memberBotIdsCsv: String,
    val lastPreview: String = "",
    val lastMessageAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    indices = [Index(value = ["roomId", "createdAt"])]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val isUser: Boolean,
    val body: String,
    val planJson: String? = null,
    val requestCostUnits: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "approvals",
    indices = [Index(value = ["roomId", "status", "createdAt"])]
)
data class ApprovalEntity(
    @PrimaryKey val id: String,
    val roomId: String,
    val botId: String,
    val layer: String,
    val toolName: String,
    val summary: String,
    val payloadJson: String,
    val riskReason: String,
    val status: ApprovalStatus = ApprovalStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "quota_ledger",
    indices = [
        Index(value = ["provider", "dayKey"]),
        Index(value = ["provider", "minuteBucket"])
    ]
)
data class QuotaLedgerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val provider: ProviderKind,
    val modelId: String,
    val dayKey: String,
    val minuteBucket: Long,
    val stepsCoalesced: Int,
    val estPromptTokens: Int,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "routines")
data class RoutineEntity(
    @PrimaryKey val id: String,
    val botId: String,
    val title: String,
    val prompt: String,
    val intervalHours: Long,
    val enabled: Boolean = true,
    val lastRunAt: Long = 0L
)

@Fts4
@Entity(tableName = "memory_fts")
data class MemoryFtsEntity(
    val botId: String,
    val fact: String
)

@Entity(tableName = "pending_continuations")
data class PendingContinuationEntity(
    @PrimaryKey val roomId: String,
    val botId: String,
    val originalPrompt: String,
    val excludeMessageId: Long? = null,
    val remainingStepsJson: String,
    val accumulatedOutputsJson: String,
    val passIndex: Int,
    val needsFollowUp: Boolean,
    val turboSessionId: String? = null,
    val hasUntrustedContext: Boolean = false,
    val lastScreenHash: String? = null,
    val stallRetries: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

