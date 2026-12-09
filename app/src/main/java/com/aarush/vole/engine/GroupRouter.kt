package com.aarush.vole.engine

import com.aarush.vole.data.db.BotEntity

/**
 * Resolves which member bot(s) should respond to a user message in a multi-agent group chat.
 * - "@all" triggers every member bot in order.
 * - One or more "@handle" mentions trigger those specific bots in mention order.
 * - No matching mention routes to the group's lead (first) member bot.
 */
object GroupRouter {
    private val MENTION_REGEX = Regex("""(?<![A-Za-z0-9._%+-])@([A-Za-z0-9_-]+)""")

    fun resolveTargetBots(prompt: String, members: List<BotEntity>): List<BotEntity> {
        if (members.isEmpty()) return emptyList()
        val mentions = MENTION_REGEX.findAll(prompt)
            .map { it.groupValues[1].lowercase() }
            .toList()
        if (mentions.any { it == "all" || it == "everyone" }) {
            return members.distinctBy { it.id }
        }
        val byHandle = members.groupBy { it.handle.trim().removePrefix("@").lowercase() }
        val matched = mentions.flatMap { byHandle[it].orEmpty() }.distinctBy { it.id }
        return matched.ifEmpty { listOf(members.first()) }
    }
}
