package com.aarush.vole.engine

import com.aarush.vole.data.db.BotEntity

/**
 * Resolves @bot mentions in group rooms and coalesces rapid user bursts into a single
 * heavy request so multi-bot rooms stay well within free-tier daily budgets.
 */
object GroupRouter {
    private val mentionRegex = Regex("@([A-Za-z0-9_]{2,24})")

    fun resolveTargetBots(message: String, roomBots: List<BotEntity>): List<BotEntity> {
        if (roomBots.isEmpty()) return emptyList()
        val handles = mentionRegex.findAll(message).map { it.groupValues[1].lowercase() }.toSet()
        if (handles.isEmpty()) return listOf(roomBots.first())
        val matched = roomBots.filter { it.handle.lowercase() in handles }
        return matched.ifEmpty { listOf(roomBots.first()) }
    }

    fun coalesceBurst(bufferedMessages: List<String>): String =
        bufferedMessages.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}
