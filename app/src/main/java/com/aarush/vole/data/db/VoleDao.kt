package com.aarush.vole.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VoleDao {
    @Query("SELECT * FROM bots ORDER BY updatedAt DESC")
    fun observeBots(): Flow<List<BotEntity>>

    @Query("SELECT * FROM bots WHERE id = :botId LIMIT 1")
    suspend fun getBot(botId: String): BotEntity?

    @Query("SELECT * FROM bots WHERE LOWER(handle) = LOWER(:handle) LIMIT 1")
    suspend fun getBotByHandle(handle: String): BotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBot(bot: BotEntity)

    @Query("SELECT * FROM rooms ORDER BY lastMessageAt DESC")
    fun observeRooms(): Flow<List<RoomEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRoom(room: RoomEntity)

    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY createdAt ASC")
    fun observeMessages(roomId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recentMessages(roomId: String, limit: Int): List<MessageEntity>

    @Insert
    suspend fun insertMessage(msg: MessageEntity): Long

    @Query("SELECT * FROM approvals WHERE roomId = :roomId AND status = 'PENDING' ORDER BY createdAt ASC")
    fun observePendingApprovals(roomId: String): Flow<List<ApprovalEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApproval(item: ApprovalEntity)

    /** Flips PENDING -> APPROVED atomically; returns 0 if someone already handled it (double tap). */
    @Query("UPDATE approvals SET status = 'APPROVED' WHERE id = :id AND status = 'PENDING'")
    suspend fun claimApproval(id: String): Int

    @Query("UPDATE approvals SET status = :status WHERE id = :id")
    suspend fun setApprovalStatus(id: String, status: ApprovalStatus)

    @Insert
    suspend fun logQuota(entry: QuotaLedgerEntity)

    @Query("SELECT COUNT(*) FROM quota_ledger WHERE provider = :provider AND dayKey = :dayKey")
    suspend fun countDailyRequests(provider: ProviderKind, dayKey: String): Int

    @Query("SELECT COUNT(*) FROM quota_ledger WHERE provider = :provider AND minuteBucket = :minuteBucket")
    suspend fun countMinuteRequests(provider: ProviderKind, minuteBucket: Long): Int

    @Query("SELECT COALESCE(SUM(stepsCoalesced), 0) FROM quota_ledger WHERE dayKey = :dayKey")
    suspend fun sumCoalescedStepsToday(dayKey: String): Int

    @Insert
    suspend fun insertMemoryFact(entry: MemoryFtsEntity)

    @Query("SELECT fact FROM memory_fts WHERE botId = :botId AND memory_fts MATCH :ftsQuery LIMIT :limit")
    suspend fun searchMemory(botId: String, ftsQuery: String, limit: Int = 5): List<String>

    @Query("SELECT * FROM routines WHERE enabled = 1")
    suspend fun enabledRoutines(): List<RoutineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRoutine(routine: RoutineEntity)
}
