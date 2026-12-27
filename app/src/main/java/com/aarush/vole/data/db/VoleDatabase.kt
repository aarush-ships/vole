package com.aarush.vole.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class VoleConverters {
    @TypeConverter fun fromProvider(v: ProviderKind): String = v.name
    @TypeConverter fun toProvider(v: String): ProviderKind =
        runCatching { ProviderKind.valueOf(v) }.getOrDefault(ProviderKind.GEMINI_FREE)
    @TypeConverter fun fromPerm(v: PermissionMode): String = v.name
    @TypeConverter fun toPerm(v: String): PermissionMode =
        runCatching { PermissionMode.valueOf(v) }.getOrDefault(PermissionMode.ASK_ALWAYS)
    @TypeConverter fun fromApproval(v: ApprovalStatus): String = v.name
    @TypeConverter fun toApproval(v: String): ApprovalStatus =
        runCatching { ApprovalStatus.valueOf(v) }.getOrDefault(ApprovalStatus.EXPIRED)
}

@Database(
    entities = [
        BotEntity::class,
        RoomEntity::class,
        MessageEntity::class,
        ApprovalEntity::class,
        QuotaLedgerEntity::class,
        RoutineEntity::class,
        MemoryFtsEntity::class,
        PendingContinuationEntity::class
    ],
    version = 3,
    exportSchema = true
)
@TypeConverters(VoleConverters::class)
abstract class VoleDatabase : RoomDatabase() {
    abstract fun dao(): VoleDao

    companion object {
        @Volatile private var instance: VoleDatabase? = null

        /** v2 (0.2.0) only added indexes on messages, approvals and quota_ledger. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_roomId_createdAt` ON `messages` (`roomId`, `createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_approvals_roomId_status_createdAt` ON `approvals` (`roomId`, `status`, `createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_quota_ledger_provider_dayKey` ON `quota_ledger` (`provider`, `dayKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_quota_ledger_provider_minuteBucket` ON `quota_ledger` (`provider`, `minuteBucket`)")
            }
        }

        /** v3 (0.3.0) adds pending_continuations so paused multi-step runs survive approvals. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_continuations` (" +
                        "`roomId` TEXT NOT NULL, " +
                        "`botId` TEXT NOT NULL, " +
                        "`originalPrompt` TEXT NOT NULL, " +
                        "`excludeMessageId` INTEGER, " +
                        "`remainingStepsJson` TEXT NOT NULL, " +
                        "`accumulatedOutputsJson` TEXT NOT NULL, " +
                        "`passIndex` INTEGER NOT NULL, " +
                        "`needsFollowUp` INTEGER NOT NULL, " +
                        "`turboSessionId` TEXT, " +
                        "`hasUntrustedContext` INTEGER NOT NULL, " +
                        "`lastScreenHash` TEXT, " +
                        "`stallRetries` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`roomId`))"
                )
            }
        }

        fun get(ctx: Context): VoleDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, VoleDatabase::class.java, "vole.db")
                // Keep bots, chats, memory and routines across updates.
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
                .also { instance = it }
        }
    }
}
