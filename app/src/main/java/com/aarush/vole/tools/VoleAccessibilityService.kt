package com.aarush.vole.tools

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Layer 3 phone control ("Phone Use"):
 * Captures compact, token-pruned UI trees (max 60 interactive nodes) to save free-tier tokens
 * and executes tap/type/scroll/navigation gated by KillSwitchService.
 */
class VoleAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // On-demand snapshots only; no passive background scraping.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    fun abortPending() {
        // Future gesture queues cancel cleanly here.
    }

    fun compactUiSnapshot(maxNodes: Int = 60): String {
        if (KillSwitchService.isKilled.get()) return "[BLOCKED: Kill switch active]"
        val root = rootInActiveWindow ?: return "[No active window]"
        val lines = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var idx = 0

        while (queue.isNotEmpty() && lines.size < maxNodes) {
            val node = queue.removeFirst()
            val label = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty().trim()
            val interactive = node.isClickable || node.isEditable || node.isScrollable
            if (interactive || label.isNotEmpty()) {
                val flags = buildString {
                    if (node.isClickable) append("C")
                    if (node.isEditable) append("E")
                    if (node.isScrollable) append("S")
                }
                if (label.isNotEmpty() || flags.isNotEmpty()) {
                    lines.add("#${idx++}[$flags] ${label.take(64)}")
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return lines.joinToString("\n")
    }

    fun tapByLabel(query: String): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        val root = rootInActiveWindow ?: return ToolExecResult(false, "No active window")
        val matches = root.findAccessibilityNodeInfosByText(query)
        val target = matches.firstOrNull { it.isClickable } ?: matches.firstOrNull()?.parent
            ?: return ToolExecResult(false, "UI node not found: $query")
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return ToolExecResult(ok, if (ok) "Tapped '$query'" else "Tap failed for '$query'")
    }

    fun typeIntoFocused(text: String): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        val root = rootInActiveWindow ?: return ToolExecResult(false, "No active window")
        val focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return ToolExecResult(false, "No focused input field")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return ToolExecResult(ok, if (ok) "Entered ${text.length} chars" else "Failed to set text")
    }

    fun navigate(action: String): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        val global = when (action.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            else -> return ToolExecResult(false, "Unknown nav action: $action")
        }
        val ok = performGlobalAction(global)
        return ToolExecResult(ok, "Global action $action -> $ok")
    }

    companion object {
        @Volatile var activeInstance: VoleAccessibilityService? = null
    }
}
