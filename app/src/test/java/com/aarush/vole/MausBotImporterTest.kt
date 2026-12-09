package com.aarush.vole

import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.MausBotImporter
import org.junit.Assert.*
import org.junit.Test

class MausBotImporterTest {
    @Test
    fun importedBotDefaultsToLeastPrivilegeWithAllLayersOff() {
        val raw = """```json
{"name":"Researcher","handle":"scout2","role":"Analyst","instructions":"Be concise.","model":"deepseek/deepseek-r1:free"}
```"""
        val bot = MausBotImporter.parseToBot(raw).getOrThrow()
        assertEquals("Researcher", bot.name)
        assertEquals("scout2", bot.handle)
        assertEquals(ProviderKind.OPENROUTER_FREE, bot.provider)
        assertEquals(PermissionMode.ASK_ALWAYS, bot.permissionMode)
        assertFalse(bot.allowIntents)
        assertFalse(bot.allowTermux)
        assertFalse(bot.allowAccessibility)
    }

    @Test
    fun rejectsOversizedImportPayload() {
        val huge = "{\"name\":\"x\",\"instructions\":\"" + "a".repeat(40_000) + "\"}"
        assertTrue(MausBotImporter.parseToBot(huge).isFailure)
    }
}
