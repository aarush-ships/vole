package com.aarush.vole.tools

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.aarush.vole.engine.LoopGuard
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

data class TapRippleEvent(val x: Float, val y: Float, val timestampMs: Long)

/**
 * Layer 3 phone control ("Phone Use"):
 * - Multi-window selection (excludes Vole overlay, IME, and system windows)
 * - Tracks IME visibility & bounds for occlusion avoidance
 * - Event-driven screen settling (250ms quiet debounce, 1800ms cap)
 * - Prunes layout wrappers, emits up to 120 semantic nodes, caches #idx refs
 * - tapNode: #idx -> viewId suffix -> exact text/desc -> partial match, ancestor click -> gesture fallback
 * - typeText: focus/bottom-most editable fallback, 3-tier injection, mandatory refresh() read-back verification
 * - Real API 30+ takeScreenshot() resized <=1080px with optional Set-of-Mark grid
 */
class VoleAccessibilityService : AccessibilityService() {
    private val lastUiEventMs = AtomicLong(0L)
    private val aborted = AtomicBoolean(false)
    val screenshotSentThisTurn = AtomicBoolean(false)

    @Volatile private var cachedSnapshot: ParsedScreenSnapshot? = null
    @Volatile private var cachedLiveNodes: Map<Int, AccessibilityNodeInfo> = emptyMap()
    @Volatile var activePackage: String = ""
        private set

    private var overlayHud: AgentOverlayHud? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        _activeState.value = true
        overlayHud = AgentOverlayHud(this).also { it.attach() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            lastUiEventMs.set(System.currentTimeMillis())
            val pkg = event.packageName?.toString().orEmpty()
            if (pkg.isNotEmpty() && pkg != packageName && pkg != "com.android.systemui") {
                activePackage = pkg
            }
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        overlayHud?.detach()
        overlayHud = null
        if (activeInstance === this) {
            activeInstance = null
            _activeState.value = false
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        overlayHud?.detach()
        overlayHud = null
        if (activeInstance === this) {
            activeInstance = null
            _activeState.value = false
        }
        super.onDestroy()
    }

    fun abortPending() {
        aborted.set(true)
        screenshotSentThisTurn.set(false)
    }

    fun resetTurnFlags() {
        aborted.set(false)
    }

    fun clearScreenshotGate() {
        screenshotSentThisTurn.set(false)
    }

    /** Event-driven settling helper replacing fixed sleeps. */
    suspend fun awaitScreenSettled(debounceMs: Long = 250L, maxWaitMs: Long = 1_800L) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < maxWaitMs) {
            if (KillSwitchService.isKilled.get() || aborted.get()) return
            val quietFor = System.currentTimeMillis() - lastUiEventMs.get()
            if (lastUiEventMs.get() >= start && quietFor >= debounceMs) return
            if (lastUiEventMs.get() < start && System.currentTimeMillis() - start >= debounceMs) return
            delay(50L)
        }
    }

    private fun captureLiveWindows(): Pair<List<UiWindowSnapshot>, Map<Int, AccessibilityNodeInfo>> {
        val liveList = runCatching { windows }.getOrNull().orEmpty()
        val snapshots = mutableListOf<UiWindowSnapshot>()
        val tempRefMap = linkedMapOf<Int, AccessibilityNodeInfo>()

        if (liveList.isEmpty()) {
            val fallbackRoot = rootInActiveWindow ?: return emptyList<UiWindowSnapshot>() to emptyMap()
            val pkg = fallbackRoot.packageName?.toString().orEmpty()
            val rect = Rect().also { fallbackRoot.getBoundsInScreen(it) }
            val converted = convertNode(fallbackRoot, 0, tempRefMap)
            snapshots += UiWindowSnapshot(
                type = UiWindowSnapshot.TYPE_APPLICATION,
                layer = 0,
                isActive = true,
                isFocused = true,
                packageName = pkg,
                bounds = rect.toUiRect(),
                root = converted
            )
            return snapshots to tempRefMap
        }

        for (win in liveList) {
            val mappedType = when (win.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> UiWindowSnapshot.TYPE_APPLICATION
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> UiWindowSnapshot.TYPE_INPUT_METHOD
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> UiWindowSnapshot.TYPE_ACCESSIBILITY_OVERLAY
                else -> UiWindowSnapshot.TYPE_SYSTEM
            }
            val bounds = Rect().also { win.getBoundsInScreen(it) }.toUiRect()
            val rootNode = if (mappedType == UiWindowSnapshot.TYPE_APPLICATION) win.root else null
            val pkg = rootNode?.packageName?.toString().orEmpty()
            val rootSnap = if (rootNode != null) convertNode(rootNode, 0, tempRefMap) else null
            snapshots += UiWindowSnapshot(
                type = mappedType,
                layer = win.layer,
                isActive = win.isActive,
                isFocused = win.isFocused,
                packageName = pkg,
                bounds = bounds,
                root = rootSnap
            )
        }
        return snapshots to tempRefMap
    }

    private fun convertNode(
        node: AccessibilityNodeInfo,
        depth: Int,
        sink: MutableMap<Int, AccessibilityNodeInfo>,
        counter: IntArray = intArrayOf(0)
    ): UiNodeSnapshot {
        val rect = Rect().also { node.getBoundsInScreen(it) }
        val key = counter[0]++
        if (key < 2_000) sink[key] = node
        val children = if (depth < 24 && counter[0] < 2_000) {
            buildList {
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { child -> add(convertNode(child, depth + 1, sink, counter)) }
                }
            }
        } else {
            emptyList()
        }
        return UiNodeSnapshot(
            className = node.className?.toString().orEmpty(),
            viewId = node.viewIdResourceName.orEmpty(),
            text = node.text?.toString().orEmpty(),
            contentDesc = node.contentDescription?.toString().orEmpty(),
            bounds = rect.toUiRect(),
            isClickable = node.isClickable,
            isEditable = node.isEditable,
            isFocusable = node.isFocusable,
            isFocused = node.isFocused,
            isScrollable = node.isScrollable,
            isVisibleToUser = node.isVisibleToUser,
            children = children
        )
    }

    private fun refreshSnapshot(maxNodes: Int = UiTreeAnalyzer.DEFAULT_MAX_NODES): ParsedScreenSnapshot {
        val (windowSnaps, liveMap) = captureLiveWindows()
        val parsed = UiTreeAnalyzer.buildCompactSnapshot(windowSnaps, maxNodes)
        cachedSnapshot = parsed
        cachedLiveNodes = liveMap
        if (parsed.appPackage != "none" && parsed.appPackage != "unknown") {
            activePackage = parsed.appPackage
        }
        return parsed
    }

    fun compactUiSnapshot(maxNodes: Int = UiTreeAnalyzer.DEFAULT_MAX_NODES): String {
        if (KillSwitchService.isKilled.get()) return "[BLOCKED: Kill switch active]"
        return refreshSnapshot(maxNodes).text
    }

    fun currentCanonicalHash(): String? {
        if (KillSwitchService.isKilled.get()) return null
        val snap = refreshSnapshot()
        if (snap.appPackage == "none" || snap.canonicalNodes.isEmpty()) return null
        return LoopGuard.canonicalScreenHash(snap.appPackage, snap.canonicalNodes)
    }

    fun activeAppPackageName(): String =
        cachedSnapshot?.appPackage?.takeUnless { it == "none" || it == "unknown" } ?: activePackage

    /** Legacy alias delegating to tapNode. */
    fun tapByLabel(query: String): ToolExecResult = tapNode(target = query)

    /**
     * Resolution order: (a) #idx -> (b) viewId suffix -> (c) exact text/desc -> (d) partial.
     * Checks IME occlusion first, walks clickable ancestors (max 6 hops), falls back to dispatchGesture.
     */
    fun tapNode(target: String, x: Int? = null, y: Int? = null): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        if (x != null && y != null) {
            if (!screenshotSentThisTurn.get()) {
                return ToolExecResult(false, "Coordinate click_at disabled: no screenshot was sent in this turn. Use snapshot + tap{target}.")
            }
            val ok = performGestureTap(x.toFloat(), y.toFloat())
            return ToolExecResult(ok, if (ok) "Tapped ($x, $y)" else "Gesture tap cancelled at ($x, $y)")
        }
        if (target.isBlank()) return ToolExecResult(false, "Missing target to tap")

        var snap = refreshSnapshot()
        var ref = UiTreeAnalyzer.resolveTarget(target, snap.nodeMap)
            ?: return ToolExecResult(false, "UI node not found: $target")

        // If occluded by IME keyboard, dismiss keyboard and re-snapshot before tapping.
        if (UiTreeAnalyzer.isOccludedByIme(ref.bounds, snap.imeVisible, snap.imeTopY)) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            Thread.sleep(280L)
            snap = refreshSnapshot()
            ref = UiTreeAnalyzer.resolveTarget(target, snap.nodeMap) ?: ref
            if (UiTreeAnalyzer.isOccludedByIme(ref.bounds, snap.imeVisible, snap.imeTopY)) {
                return ToolExecResult(false, "Target '$target' is still occluded by keyboard (IME top=${snap.imeTopY}). Scroll first.")
            }
        }

        val liveNode = findLiveNodeMatching(ref)
        if (liveNode != null) {
            val clickable = if (liveNode.isClickable) liveNode else clickableAncestor(liveNode, maxHops = 6)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return ToolExecResult(true, "Tapped #${ref.index} '${ref.text.ifBlank { ref.desc.ifBlank { ref.viewId } }}'")
            }
        }

        // Gesture fallback for Compose / WebView / icon-only buttons.
        val siblings = snap.nodeMap.values.filter { it.index != ref.index }.map { it.bounds }
        val (tx, ty) = UiTreeAnalyzer.computeSafeTapPoint(ref.bounds, siblings)
        val ok = performGestureTap(tx.toFloat(), ty.toFloat())
        return ToolExecResult(
            ok,
            if (ok) "Gesture-tapped #${ref.index} at ($tx,$ty)" else "Tap & gesture failed/cancelled for '$target'"
        )
    }

    private fun performGestureTap(x: Float, y: Float): Boolean {
        _lastTapRipple.value = TapRippleEvent(x, y, System.currentTimeMillis())
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completed.set(true)
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.w(TAG, "dispatchGesture cancelled at ($x, $y)")
                    completed.set(false)
                    latch.countDown()
                }
            },
            null
        )
        if (!dispatched) {
            Log.w(TAG, "dispatchGesture returned false at ($x, $y)")
            return false
        }
        latch.await(900L, TimeUnit.MILLISECONDS)
        return completed.get()
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo, maxHops: Int = 6): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (cur != null && depth < maxHops) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun findLiveNodeMatching(ref: SnapshotNodeRef): AccessibilityNodeInfo? {
        val exactRect = Rect(ref.bounds.left, ref.bounds.top, ref.bounds.right, ref.bounds.bottom)
        val r = Rect()
        // First match by viewId + bounds, then bounds + text/desc.
        return cachedLiveNodes.values.firstOrNull { node ->
            node.getBoundsInScreen(r)
            r == exactRect && (ref.viewId.isBlank() || node.viewIdResourceName == ref.viewId)
        } ?: cachedLiveNodes.values.firstOrNull { node ->
            node.getBoundsInScreen(r)
            r == exactRect
        }
    }

    /** Legacy alias delegating to typeText. */
    fun typeIntoFocused(text: String): ToolExecResult = typeText(target = null, text = text)

    /**
     * 3-tier text injection ladder with mandatory post-type read-back verification:
     * 1) ACTION_SET_TEXT
     * 2) API 33+ AccessibilityService.getInputMethod().currentInputConnection.commitText()
     * 3) Sensitive ClipboardManager + ACTION_PASTE + immediate clearPrimaryClip()
     */
    fun typeText(target: String?, text: String): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        val snap = refreshSnapshot()
        val appRoot = findLiveAppRoot()
        var node: AccessibilityNodeInfo? = null

        if (!target.isNullOrBlank()) {
            val ref = UiTreeAnalyzer.resolveTarget(target, snap.nodeMap)
                ?: return ToolExecResult(false, "Input target not found: $target")
            node = findLiveNodeMatching(ref)
        }
        if (node == null) {
            node = appRoot?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }
        if (node == null) {
            val fallbackRef = UiTreeAnalyzer.findEditableFallback(snap.nodeMap)
            if (fallbackRef != null) node = findLiveNodeMatching(fallbackRef)
        }
        if (node == null) {
            return ToolExecResult(false, "No editable input field found on screen")
        }

        // Click & focus, wait 150ms for IME/Compose focus settling.
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        Thread.sleep(150L)
        node.refresh()

        // Tier 1: ACTION_SET_TEXT
        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var usedTier = "ACTION_SET_TEXT"
        val setOk = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)
        Thread.sleep(100L)
        node.refresh()
        if (setOk && UiTreeAnalyzer.verifyTypedText(node.text?.toString(), text)) {
            return ToolExecResult(true, "Typed ${text.length} chars via $usedTier (verified)")
        }

        // Tier 2: API 33+ Accessibility InputMethod commitText
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ic = runCatching { inputMethod?.currentInputConnection }.getOrNull()
            if (ic != null) {
                usedTier = "IME_COMMIT_TEXT"
                val committed = runCatching {
                    ic.commitText(text, 1, null)
                    true
                }.getOrDefault(false)
                if (committed) {
                    Thread.sleep(120L)
                    node.refresh()
                    if (UiTreeAnalyzer.verifyTypedText(node.text?.toString(), text)) {
                        return ToolExecResult(true, "Typed ${text.length} chars via $usedTier (verified)")
                    }
                }
            }
        }

        // Tier 3: Sensitive Clipboard + ACTION_PASTE + immediate clear
        usedTier = "CLIPBOARD_PASTE"
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("vole_inject", text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        try {
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            Thread.sleep(120L)
            node.refresh()
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { cm.clearPrimaryClip() }
            } else {
                runCatching { cm.setPrimaryClip(ClipData.newPlainText("", "")) }
            }
        }

        val readBack = node.text?.toString().orEmpty()
        return if (UiTreeAnalyzer.verifyTypedText(readBack, text)) {
            ToolExecResult(true, "Typed ${text.length} chars via $usedTier (verified)")
        } else {
            ToolExecResult(
                false,
                "Text injection failed verification across all 3 tiers (read back '${readBack.take(40)}')"
            )
        }
    }

    /**
     * Real API 30+ AccessibilityService.takeScreenshot() resized <=1080px with optional Set-of-Mark grid overlay.
     */
    fun captureScreenshot(withSetOfMarkGrid: Boolean = true): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ToolExecResult(false, "Real screenshot capture requires Android 11+ (API 30).")
        }
        val latch = CountDownLatch(1)
        var result: ToolExecResult? = null
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                        screenshot.hardwareBuffer.close()
                        if (hw == null) {
                            result = ToolExecResult(false, "Screenshot buffer empty")
                            return
                        }
                        val sw = hw.copy(Bitmap.Config.ARGB_8888, true)
                        hw.recycle()
                        val maxDim = 1080f
                        val scale = (maxDim / max(sw.width, sw.height).toFloat()).coerceAtMost(1f)
                        val scaled = if (scale < 1f) {
                            Bitmap.createScaledBitmap(sw, (sw.width * scale).toInt(), (sw.height * scale).toInt(), true)
                                .also { sw.recycle() }
                        } else {
                            sw
                        }
                        if (withSetOfMarkGrid) {
                            drawSetOfMarkGrid(scaled)
                        }
                        val out = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
                        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        val w = scaled.width
                        val h = scaled.height
                        scaled.recycle()
                        screenshotSentThisTurn.set(true)
                        result = ToolExecResult(
                            ok = true,
                            output = "Captured ${w}x${h} screenshot${if (withSetOfMarkGrid) " with Set-of-Mark grid" else ""}. Coordinate click_at enabled for this turn.",
                            imageBase64 = b64,
                            imageMimeType = "image/jpeg"
                        )
                    } catch (err: Exception) {
                        result = ToolExecResult(false, "Screenshot encode failed: ${err.message}")
                    } finally {
                        latch.countDown()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    result = ToolExecResult(false, "takeScreenshot failed with error code $errorCode")
                    latch.countDown()
                }
            }
        )
        latch.await(4_000L, TimeUnit.MILLISECONDS)
        return result ?: ToolExecResult(false, "Screenshot timed out")
    }

    private fun drawSetOfMarkGrid(bitmap: Bitmap) {
        val canvas = Canvas(bitmap)
        val linePaint = Paint().apply {
            color = Color.argb(95, 224, 101, 74)
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
        val labelPaint = Paint().apply {
            color = Color.argb(210, 255, 255, 255)
            textSize = (bitmap.width / 38f).coerceAtLeast(18f)
            isAntiAlias = true
        }
        val bgPaint = Paint().apply {
            color = Color.argb(145, 17, 16, 15)
            style = Paint.Style.FILL
        }
        val cols = 4
        val rows = 6
        val cw = bitmap.width.toFloat() / cols
        val rh = bitmap.height.toFloat() / rows
        for (c in 1 until cols) canvas.drawLine(c * cw, 0f, c * cw, bitmap.height.toFloat(), linePaint)
        for (r in 1 until rows) canvas.drawLine(0f, r * rh, bitmap.width.toFloat(), r * rh, linePaint)
        val colLabels = listOf("A", "B", "C", "D")
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val tag = "${colLabels[c]}${r + 1}"
                val lx = c * cw + 6f
                val ly = r * rh + labelPaint.textSize + 4f
                canvas.drawRect(lx - 2f, r * rh + 2f, lx + labelPaint.measureText(tag) + 4f, ly + 4f, bgPaint)
                canvas.drawText(tag, lx, ly, labelPaint)
            }
        }
    }

    private fun findLiveAppRoot(): AccessibilityNodeInfo? {
        val liveList = runCatching { windows }.getOrNull().orEmpty()
        val chosen = liveList
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null }
            .filter { it.root?.packageName?.toString() != packageName }
            .let { list ->
                list.filter { it.isFocused }.maxByOrNull { it.layer }
                    ?: list.filter { it.isActive }.maxByOrNull { it.layer }
                    ?: list.maxByOrNull { it.layer }
            }
        return chosen?.root ?: rootInActiveWindow
    }

    fun scroll(direction: String): ToolExecResult {
        if (KillSwitchService.isKilled.get()) return ToolExecResult(false, "Kill switch active")
        val root = findLiveAppRoot() ?: return ToolExecResult(false, "No active window")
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
        while (queue.isNotEmpty() && visited < 800) {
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
        private const val TAG = "VoleAccessibility"
        @Volatile var activeInstance: VoleAccessibilityService? = null
        private val _activeState = MutableStateFlow(false)
        val activeState: StateFlow<Boolean> = _activeState.asStateFlow()

        private val _lastTapRipple = MutableStateFlow<TapRippleEvent?>(null)
        val lastTapRipple: StateFlow<TapRippleEvent?> = _lastTapRipple.asStateFlow()
    }
}

private fun Rect.toUiRect(): UiRect = UiRect(left, top, right, bottom)
