package com.aarush.vole.tools

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Layer 3 phone control ("Phone Use"):
 * Captures compact, token-pruned UI trees (max 60 interactive nodes) to save free-tier tokens
 * and executes tap/type/scroll/navigation gated by KillSwitchService.
 */
class VoleAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        _activeState.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // On-demand snapshots only; no passive background scraping.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        if (activeInstance === this) {
            activeInstance = null
            _activeState.value = false
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
            _activeState.value = false
        }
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
        var visited = 0

        while (queue.isNotEmpty() && lines.size < maxNodes && visited < 400) {
            val node = queue.removeFirst()
            visited++
            val label = (
                node.text?.toString()?.takeIf { it.isNotBlank() }
                    ?: node.contentDescription?.toString()
                ).orEmpty().trim()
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
        if (query.isBlank()) return ToolExecResult(false, "Missing label to tap")
        val root = rootInActiveWindow ?: return ToolExecResult(false, "No active window")
        val matches = root.findAccessibilityNodeInfosByText(query)
        val target = matches.firstOrNull { it.isClickable }
            ?: matches.firstNotNullOfOrNull { clickableAncestor(it) }
            ?: return ToolExecResult(false, "UI node not found: $query")
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return ToolExecResult(ok, if (ok) "Tapped '$query'" else "Tap failed for '$query'")
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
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

    fun scroll(direction: String): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        val root = rootInActiveWindow ?: return ToolExecResult(false, "No active window")
        val target = findFirstScrollable(root) ?: return ToolExecResult(false, "Nothing scrollable on screen")
        val action = if (direction.lowercase().startsWith("back") || direction.lowercase() == "up") {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        val ok = target.performAction(action)
        return ToolExecResult(ok, if (ok) "Scrolled ${if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) "forward" else "backward"}" else "Scroll failed")
    }

    private fun findFirstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 400) {
            val node = queue.removeFirst()
            visited++
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return null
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
        private val _activeState = MutableStateFlow(false)
        val activeState: StateFlow<Boolean> = _activeState.asStateFlow()
    }
}
