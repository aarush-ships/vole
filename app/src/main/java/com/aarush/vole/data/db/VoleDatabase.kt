package com.aarush.vole.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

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
        MemoryFtsEntity::class
    ],
    version = 2,
    exportSchema = false
)
@TypeConverters(VoleConverters::class)
abstract class VoleDatabase : RoomDatabase() {
    abstract fun dao(): VoleDao

    companion object {
        @Volatile private var instance: VoleDatabase? = null

        fun get(ctx: Context): VoleDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, VoleDatabase::class.java, "vole.db")
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }
        }
    }
}
