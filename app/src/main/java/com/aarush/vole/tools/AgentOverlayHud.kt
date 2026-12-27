package com.aarush.vole.tools

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.aarush.vole.engine.AgentExecutionHudState
import com.aarush.vole.engine.HudStepProgress
import com.aarush.vole.engine.TurboSessionRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Renders a compact draggable cross-app execution pill and a transient 350ms radial tap-ripple
 * using TYPE_ACCESSIBILITY_OVERLAY so Vole never reads its own HUD into the Accessibility tree.
 */
class AgentOverlayHud(private val service: AccessibilityService) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var observeJob: Job? = null

    private var pillContainer: LinearLayout? = null
    private var pillText: TextView? = null
    private var pillProgress: ProgressBar? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var pillAttached = false

    private var rippleView: TapRippleOverlayView? = null
    private var rippleAttached = false

    fun attach() {
        if (scope != null) return
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        mainHandler.post {
            ensureRippleAttached()
            ensurePillBuilt()
        }
        observeJob = newScope.launch {
            launch {
                AgentExecutionHudState.stateFlow.collectLatest { progress ->
                    updateHud(progress)
                }
            }
            launch {
                VoleAccessibilityService.lastTapRipple.collectLatest { event ->
                    if (event != null) {
                        rippleView?.trigger(event.x, event.y)
                    }
                }
            }
        }
    }

    fun detach() {
        observeJob?.cancel()
        observeJob = null
        scope?.cancel()
        scope = null
        mainHandler.post {
            if (pillAttached && pillContainer != null) {
                runCatching { wm.removeViewImmediate(pillContainer) }
                pillAttached = false
            }
            if (rippleAttached && rippleView != null) {
                runCatching { wm.removeViewImmediate(rippleView) }
                rippleAttached = false
            }
            pillContainer = null
            rippleView = null
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        service.resources.displayMetrics
    ).toInt()

    private fun ensureRippleAttached() {
        if (rippleAttached) return
        val rv = TapRippleOverlayView(service)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        runCatching {
            wm.addView(rv, params)
            rippleView = rv
            rippleAttached = true
        }
    }

    private fun ensurePillBuilt() {
        if (pillContainer != null) return

        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#1A1917"))
            setStroke(dp(1), Color.parseColor("#2E2B27"))
            cornerRadius = dp(28).toFloat()
        }

        val root = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(dp(14), dp(4), dp(4), dp(4))
            elevation = dp(6).toFloat()
        }

        val textCol = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }

        val label = TextView(service).apply {
            setTextColor(Color.parseColor("#F5F2EC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 1
            text = "Vole ready"
        }

        val bar = ProgressBar(service, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(3)
            ).apply {
                topMargin = dp(4)
            }
            max = 100
            progress = 10
            progressDrawable = GradientDrawable().apply {
                setColor(Color.parseColor("#E0654A"))
            }
        }
        textCol.addView(label)
        textCol.addView(bar)

        val stopBg = GradientDrawable().apply {
            setColor(Color.parseColor("#F25C54"))
            cornerRadius = dp(24).toFloat()
        }
        val stopBtn = TextView(service).apply {
            text = "STOP"
            setTextColor(Color.parseColor("#11100F")) // WCAG AA >= 5.5:1 on #F25C54
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            paint.isFakeBoldText = true
            gravity = Gravity.CENTER
            background = stopBg
            minimumWidth = dp(56)
            minimumHeight = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            contentDescription = "Stop Vole agent"
            setOnClickListener {
                TurboSessionRegistry.revokeAll()
                KillSwitchService.setKilled(service, true)
                AgentExecutionHudState.clear()
            }
        }

        root.addView(textCol)
        root.addView(stopBtn)

        val params = WindowManager.LayoutParams(
            dp(290),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(48)
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        root.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (ev.rawX - touchX).toInt()
                    params.y = (startY + (ev.rawY - touchY).toInt()).coerceAtLeast(dp(16))
                    if (pillAttached) runCatching { wm.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }

        pillContainer = root
        pillText = label
        pillProgress = bar
        pillParams = params
    }

    private fun updateHud(progress: HudStepProgress) {
        if (!progress.active) {
            if (pillAttached && pillContainer != null) {
                runCatching { wm.removeViewImmediate(pillContainer) }
                pillAttached = false
            }
            return
        }
        ensurePillBuilt()
        val container = pillContainer ?: return
        val params = pillParams ?: return
        val stepPart = if (progress.totalSteps > 0) " ${progress.currentStep}/${progress.totalSteps}" else ""
        pillText?.text = "${progress.label}$stepPart".take(36)
        val pct = if (progress.totalSteps > 0) {
            ((progress.currentStep.toFloat() / progress.totalSteps.toFloat()) * 100f).toInt().coerceIn(8, 100)
        } else {
            ((progress.passIndex.toFloat() / progress.maxPasses.coerceAtLeast(1).toFloat()) * 100f).toInt().coerceIn(10, 100)
        }
        pillProgress?.progress = pct
        if (!pillAttached) {
            runCatching {
                wm.addView(container, params)
                pillAttached = true
            }
        } else {
            runCatching { wm.updateViewLayout(container, params) }
        }
    }
}

private class TapRippleOverlayView(context: Context) : View(context) {
    private var rippleX = -1f
    private var rippleY = -1f
    private var fraction = 1f
    private var animator: ValueAnimator? = null

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#E0654A")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E0654A")
    }

    fun trigger(x: Float, y: Float) {
        rippleX = x
        rippleY = y
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 350L
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                fraction = va.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rippleX < 0f || rippleY < 0f || fraction >= 1f) return
        val maxRadius = 72f
        val radius = 14f + fraction * maxRadius
        val alpha = ((1f - fraction) * 210f).toInt().coerceIn(0, 255)
        strokePaint.alpha = alpha
        fillPaint.alpha = (alpha * 0.35f).toInt().coerceIn(0, 255)
        canvas.drawCircle(rippleX, rippleY, radius, fillPaint)
        canvas.drawCircle(rippleX, rippleY, radius, strokePaint)
    }
}
