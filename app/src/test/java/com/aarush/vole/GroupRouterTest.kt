package com.aarush.vole

import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.GroupRouter
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupRouterTest {
    private val burrow = BotEntity("bot_shell", "Burrow", "burrow", "Dev", "Prompt", ProviderKind.GEMINI_FREE, "gemini-3.5-flash-lite")
    private val pilot = BotEntity("bot_pilot", "Pilot", "pilot", "Phone", "Prompt", ProviderKind.GEMINI_FREE, "gemini-3.5-flash-lite")
    private val scout = BotEntity("bot_scout", "Scout", "scout", "Research", "Prompt", ProviderKind.OPENROUTER_FREE, "openrouter/free")
    private val squad = listOf(burrow, pilot, scout)

    @Test
    fun routesToSingleMentionedBot() {
        val targets = GroupRouter.resolveTargetBots("@pilot set an alarm for 6:30 AM", squad)
        assertEquals(listOf("bot_pilot"), targets.map { it.id })
    }

    @Test
    fun routesToMultipleMentionedBotsInOrder() {
        val targets = GroupRouter.resolveTargetBots("@scout research and @burrow check Termux", squad)
        assertEquals(listOf("bot_scout", "bot_shell"), targets.map { it.id })
    }

    @Test
    fun routesToAllMembersOnAtAll() {
        val targets = GroupRouter.resolveTargetBots("@all give me a morning status", squad)
        assertEquals(listOf("bot_shell", "bot_pilot", "bot_scout"), targets.map { it.id })
    }

    @Test
    fun ignoresEmailAddressesContainingAtAllOrHandle() {
        val targets = GroupRouter.resolveTargetBots("Email bob@all.com and alice@pilot.io", squad)
        assertEquals(listOf("bot_shell"), targets.map { it.id })
    }

    @Test
    fun defaultsToLeadBotWhenNoMention() {
        val targets = GroupRouter.resolveTargetBots("Check workspace disk space", squad)
        assertEquals(listOf("bot_shell"), targets.map { it.id })
    }
}
