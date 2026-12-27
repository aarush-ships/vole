package com.aarush.vole.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Updating from 0.1.x (database v1) to 0.2.x (v2) must keep bots, chats and memory.
 * The v1 layout comes from app/schemas/.../1.json.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class VoleMigrationTest {

    private val dbName = "vole-migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        VoleDatabase::class.java
    )

    @Test
    fun upgradeFrom1To2KeepsBotsChatsAndMemory() {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO bots (id, name, handle, roleTag, systemPrompt, provider, modelId, permissionMode, " +
                    "allowIntents, allowTermux, allowAccessibility, memorySummary, updatedAt) VALUES " +
                    "('b1', 'Scout', '@scout', 'helper', 'Be brief', 'GEMINI_FREE', 'gemini', 'AUTO_SAFE', 1, 1, 0, '', 0)"
            )
            execSQL("INSERT INTO rooms (id, title, isGroup, memberBotIdsCsv, lastPreview, lastMessageAt) VALUES ('r1', 'Chat', 0, 'b1', '', 0)")
            execSQL(
                "INSERT INTO messages (roomId, senderId, senderName, isUser, body, planJson, requestCostUnits, createdAt) " +
                    "VALUES ('r1', 'me', 'Me', 1, 'hello', NULL, 0, 5)"
            )
            execSQL("INSERT INTO memory_fts (botId, fact) VALUES ('b1', 'likes tea')")
            close()
        }

        // Fails if the migrated schema (including the new indexes) does not match v2.
        helper.runMigrationsAndValidate(dbName, 2, true, VoleDatabase.MIGRATION_1_2).close()

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            VoleDatabase::class.java,
            dbName
        ).addMigrations(VoleDatabase.MIGRATION_1_2, VoleDatabase.MIGRATION_2_3).allowMainThreadQueries().build()
        try {
            val sql = db.openHelper.readableDatabase
            fun count(q: String) = sql.query(q).use { it.moveToFirst(); it.getInt(0) }
            assertEquals(1, count("SELECT COUNT(*) FROM bots"))
            assertEquals(1, count("SELECT COUNT(*) FROM messages WHERE body = 'hello'"))
            assertEquals(1, count("SELECT COUNT(*) FROM memory_fts WHERE memory_fts MATCH 'tea'"))
            assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name = 'index_messages_roomId_createdAt'"))
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradeFrom2To3PreservesDataAndCreatesPendingContinuations() {
        val v2DbName = "vole-migration-2-3-test.db"
        helper.createDatabase(v2DbName, 2).apply {
            execSQL(
                "INSERT INTO bots (id, name, handle, roleTag, systemPrompt, provider, modelId, permissionMode, " +
                    "allowIntents, allowTermux, allowAccessibility, memorySummary, updatedAt) VALUES " +
                    "('b2', 'Pilot', 'pilot', 'ui', 'Act fast', 'GEMINI_FREE', 'gemini-3.5-flash-lite', 'AUTO_SAFE', 1, 0, 1, '', 0)"
            )
            execSQL("INSERT INTO rooms (id, title, isGroup, memberBotIdsCsv, lastPreview, lastMessageAt) VALUES ('r2', 'Pilot', 0, 'b2', '', 0)")
            close()
        }

        helper.runMigrationsAndValidate(v2DbName, 3, true, VoleDatabase.MIGRATION_2_3).close()

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            VoleDatabase::class.java,
            v2DbName
        ).addMigrations(VoleDatabase.MIGRATION_1_2, VoleDatabase.MIGRATION_2_3).allowMainThreadQueries().build()
        try {
            val sql = db.openHelper.readableDatabase
            fun count(q: String) = sql.query(q).use { it.moveToFirst(); it.getInt(0) }
            assertEquals(1, count("SELECT COUNT(*) FROM bots WHERE id = 'b2'"))
            assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name = 'pending_continuations'"))
        } finally {
            db.close()
        }
    }
}
