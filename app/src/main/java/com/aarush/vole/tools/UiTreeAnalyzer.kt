package com.aarush.vole.tools

import com.aarush.vole.engine.CanonicalNode
import kotlinx.serialization.Serializable

@Serializable
data class UiRect(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = left + width / 2
    val centerY: Int get() = top + height / 2
    fun isValid(): Boolean = width > 0 && height > 0
    fun contains(x: Int, y: Int): Boolean = x in left..right && y in top..bottom
    fun overlaps(other: UiRect): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top
}

@Serializable
data class UiNodeSnapshot(
    val className: String = "",
    val viewId: String = "",
    val text: String = "",
    val contentDesc: String = "",
    val bounds: UiRect = UiRect(),
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isFocusable: Boolean = false,
    val isFocused: Boolean = false,
    val isScrollable: Boolean = false,
    val isVisibleToUser: Boolean = true,
    val children: List<UiNodeSnapshot> = emptyList()
)

@Serializable
data class UiWindowSnapshot(
    val type: Int = TYPE_APPLICATION,
    val layer: Int = 0,
    val isActive: Boolean = false,
    val isFocused: Boolean = false,
    val packageName: String = "",
    val bounds: UiRect = UiRect(),
    val root: UiNodeSnapshot? = null
) {
    companion object {
        const val TYPE_APPLICATION = 1
        const val TYPE_INPUT_METHOD = 2
        const val TYPE_SYSTEM = 3
        const val TYPE_ACCESSIBILITY_OVERLAY = 4
    }
}

@Serializable
data class UiWindowBundle(
    val windows: List<UiWindowSnapshot> = emptyList()
)

data class SnapshotNodeRef(
    val index: Int,
    val bounds: UiRect,
    val viewId: String,
    val text: String,
    val desc: String,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isFocused: Boolean,
    val isScrollable: Boolean,
    val className: String
)

data class ImeState(val visible: Boolean, val topY: Int)

data class ParsedScreenSnapshot(
    val appPackage: String,
    val imeVisible: Boolean,
    val imeTopY: Int,
    val focusedIdx: Int?,
    val text: String,
    val nodeMap: Map<Int, SnapshotNodeRef>,
    val canonicalNodes: List<CanonicalNode>
)

/**
 * Pure-Kotlin screen tree analyzer shared by VoleAccessibilityService and JVM golden replay tests.
 */
object UiTreeAnalyzer {
    private val LAYOUT_WRAPPERS = setOf(
        "FrameLayout", "LinearLayout", "RelativeLayout", "ViewGroup", "ConstraintLayout", "CoordinatorLayout"
    )
    private const val MAX_VISITED = 2_000
    const val DEFAULT_MAX_NODES = 120

    fun selectActiveAppWindow(windows: List<UiWindowSnapshot>): UiWindowSnapshot? {
        val candidates = windows.filter { w ->
            w.type == UiWindowSnapshot.TYPE_APPLICATION &&
                w.root != null &&
                w.packageName != "com.aarush.vole"
        }
        val appWindows = candidates.ifEmpty {
            windows.filter { w -> w.type == UiWindowSnapshot.TYPE_APPLICATION && w.root != null }
        }
        return appWindows.filter { it.isFocused }.maxByOrNull { it.layer }
            ?: appWindows.filter { it.isActive }.maxByOrNull { it.layer }
            ?: appWindows.maxByOrNull { it.layer }
    }

    fun detectImeState(windows: List<UiWindowSnapshot>): ImeState {
        val imeWindow = windows
            .filter { it.type == UiWindowSnapshot.TYPE_INPUT_METHOD && it.bounds.isValid() && it.bounds.height > 80 }
            .maxByOrNull { it.layer }
            ?: return ImeState(visible = false, topY = 0)
        return ImeState(visible = true, topY = imeWindow.bounds.top)
    }

    fun buildCompactSnapshot(
        windows: List<UiWindowSnapshot>,
        maxNodes: Int = DEFAULT_MAX_NODES
    ): ParsedScreenSnapshot {
        val ime = detectImeState(windows)
        val appWin = selectActiveAppWindow(windows)
        val pkg = appWin?.packageName?.ifBlank { "unknown" } ?: "none"
        val root = appWin?.root
        if (root == null) {
            return ParsedScreenSnapshot(
                appPackage = pkg,
                imeVisible = ime.visible,
                imeTopY = ime.topY,
                focusedIdx = null,
                text = "APP: $pkg | IME_VISIBLE: ${ime.visible} | IME_TOP_Y: ${ime.topY} | FOCUSED: none\n[No active application window]",
                nodeMap = emptyMap(),
                canonicalNodes = emptyList()
            )
        }

        val nodeMap = linkedMapOf<Int, SnapshotNodeRef>()
        val canonicalNodes = mutableListOf<CanonicalNode>()
        val lines = mutableListOf<String>()
        val queue = ArrayDeque<UiNodeSnapshot>()
        queue.add(root)
        var visited = 0
        var idx = 0
        var focusedIdx: Int? = null

        while (queue.isNotEmpty() && lines.size < maxNodes && visited < MAX_VISITED) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser) {
                val shortClass = node.className.substringAfterLast('.').ifBlank { "View" }
                val idSuffix = viewIdSuffix(node.viewId)
                val cleanText = node.text.replace(Regex("\\s+"), " ").trim()
                val cleanDesc = node.contentDesc.replace(Regex("\\s+"), " ").trim()
                val hasSemantics = cleanText.isNotEmpty() ||
                    cleanDesc.isNotEmpty() ||
                    node.isClickable ||
                    node.isEditable ||
                    node.isScrollable ||
                    node.isFocused

                val isPrunableWrapper = shortClass in LAYOUT_WRAPPERS && !hasSemantics
                if (!isPrunableWrapper && hasSemantics && node.bounds.isValid()) {
                    val curIdx = idx++
                    if (node.isFocused && focusedIdx == null) focusedIdx = curIdx
                    val flags = buildString {
                        if (node.isClickable) append("[C]")
                        if (node.isEditable) append("[E]")
                        if (node.isFocused) append("[F]")
                        if (node.isScrollable) append("[S]")
                    }
                    val idPart = if (idSuffix.isNotEmpty()) " id=$idSuffix" else ""
                    val textPart = if (cleanText.isNotEmpty()) " text=\"${cleanText.take(80)}\"" else ""
                    val descPart = if (cleanDesc.isNotEmpty()) " desc=\"${cleanDesc.take(80)}\"" else ""
                    val b = node.bounds
                    lines.add("#$curIdx $flags $shortClass$idPart$textPart$descPart bounds=[${b.left},${b.top},${b.right},${b.bottom}]".replace("  ", " "))
                    nodeMap[curIdx] = SnapshotNodeRef(
                        index = curIdx,
                        bounds = b,
                        viewId = node.viewId,
                        text = cleanText,
                        desc = cleanDesc,
                        isClickable = node.isClickable,
                        isEditable = node.isEditable,
                        isFocused = node.isFocused,
                        isScrollable = node.isScrollable,
                        className = shortClass
                    )
                    canonicalNodes.add(
                        CanonicalNode(
                            role = shortClass,
                            text = cleanText.ifEmpty { cleanDesc },
                            viewIdSuffix = idSuffix,
                            left = b.left,
                            top = b.top,
                            right = b.right,
                            bottom = b.bottom
                        )
                    )
                }
            }
            for (child in node.children) {
                queue.add(child)
            }
        }

        val focusedLabel = focusedIdx?.let { "#$it" } ?: "none"
        val header = "APP: $pkg | IME_VISIBLE: ${ime.visible} | IME_TOP_Y: ${ime.topY} | FOCUSED: $focusedLabel"
        val fullText = if (lines.isEmpty()) header else "$header\n${lines.joinToString("\n")}"
        return ParsedScreenSnapshot(
            appPackage = pkg,
            imeVisible = ime.visible,
            imeTopY = ime.topY,
            focusedIdx = focusedIdx,
            text = fullText,
            nodeMap = nodeMap,
            canonicalNodes = canonicalNodes
        )
    }

    /**
     * Resolution order:
     * (a) #idx from cached snapshot
     * (b) exact viewIdResourceName suffix
     * (c) exact text or contentDescription
     * (d) case-insensitive partial match
     */
    fun resolveTarget(query: String, nodeMap: Map<Int, SnapshotNodeRef>): SnapshotNodeRef? {
        val clean = query.trim()
        if (clean.isEmpty() || nodeMap.isEmpty()) return null

        // (a) #idx
        if (clean.startsWith("#")) {
            clean.drop(1).toIntOrNull()?.let { idx -> nodeMap[idx]?.let { return it } }
        }
        val qLow = clean.lowercase()

        // (b) exact viewId suffix
        nodeMap.values.firstOrNull { viewIdSuffix(it.viewId).equals(clean, ignoreCase = true) }?.let { return it }

        // (c) exact text or contentDescription
        nodeMap.values.firstOrNull {
            it.text.equals(clean, ignoreCase = true) || it.desc.equals(clean, ignoreCase = true)
        }?.let { return it }

        // (d) case-insensitive partial match
        return nodeMap.values.firstOrNull {
            it.text.lowercase().contains(qLow) ||
                it.desc.lowercase().contains(qLow) ||
                viewIdSuffix(it.viewId).lowercase().contains(qLow)
        }
    }

    fun isOccludedByIme(bounds: UiRect, imeVisible: Boolean, imeTopY: Int): Boolean =
        imeVisible && imeTopY > 0 && bounds.bottom > imeTopY

    fun findEditableFallback(nodeMap: Map<Int, SnapshotNodeRef>): SnapshotNodeRef? {
        val editables = nodeMap.values.filter { it.isEditable && it.bounds.isValid() }
        return editables.firstOrNull { it.isFocused }
            ?: editables.maxByOrNull { it.bounds.bottom }
    }

    /**
     * Computes a tap point inside [targetBounds], shifting away from overlapping sibling rects
     * if the center is occluded.
     */
    fun computeSafeTapPoint(targetBounds: UiRect, siblingBounds: List<UiRect>): Pair<Int, Int> {
        val cx = targetBounds.centerX
        val cy = targetBounds.centerY
        val blockers = siblingBounds.filter { it.isValid() && it.overlaps(targetBounds) }
        if (blockers.none { it.contains(cx, cy) }) return cx to cy

        val padX = (targetBounds.width / 6).coerceAtLeast(1)
        val padY = (targetBounds.height / 6).coerceAtLeast(1)
        val xs = listOf(targetBounds.left + padX, cx, targetBounds.right - padX)
        val ys = listOf(targetBounds.top + padY, cy, targetBounds.bottom - padY)
        for (y in ys) {
            for (x in xs) {
                if (blockers.none { it.contains(x, y) }) return x to y
            }
        }
        return cx to cy
    }

    fun verifyTypedText(readBack: String?, expected: String): Boolean {
        if (expected.isEmpty()) return true
        val actual = readBack.orEmpty()
        return actual.contains(expected)
    }

    fun viewIdSuffix(viewId: String): String =
        viewId.substringAfter(":id/", missingDelimiterValue = viewId).substringAfterLast('/').trim()
}
