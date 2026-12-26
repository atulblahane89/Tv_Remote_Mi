package com.example.miirremote

import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.toColorInt
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Analog-style center joystick well with concentric recessed bevels,
 * movable satin-matte thumb-stick knob with inner chevron arrows,
 * directional rim highlights, initial-pause + auto-repeat stepping,
 * tap-to-OK, and long-press-OK support.
 */
class JoystickControlView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Direction {
        UP, DOWN, LEFT, RIGHT
    }

    interface Listener {
        fun onDirectionStep(direction: Direction)
        fun onOkTap()
        fun onOkLongPressTriggered()
        fun onOkLongPressReleased()
    }

    companion object {
        private const val INITIAL_REPEAT_DELAY_MS = 350L
        private const val REPEAT_INTERVAL_MS = 300L
        private const val LONG_PRESS_TIMEOUT_MS = 650L
        private const val RETURN_ANIM_DURATION_MS = 160L
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // Pre-parsed colors (no allocations in onDraw)
    private val bezelEdgeActiveColor = "#8E8E90".toColorInt()
    private val bezelEdgePressedColor = "#6A6A6C".toColorInt()
    private val bezelEdgeIdleColor = "#48484A".toColorInt()
    private val capRimPressedColor = "#525254".toColorInt()
    private val capRimIdleColor = "#4A4A4C".toColorInt()
    private val chevronPressedColor = "#B2B2B4".toColorInt()
    private val chevronIdleColor = "#8A8A8C".toColorInt()

    // Geometry (computed in onSizeChanged)
    private var centerX = 0f
    private var centerY = 0f
    private var outerCollarRadius = 0f
    private var wellRadius = 0f
    private var knobRadius = 0f
    private var capRadius = 0f
    private var maxTravelRadius = 0f
    private var deadzoneRadius = 0f
    private val rimArcRect = RectF()

    // Pre-allocated shaders + transform matrix for zero-allocation onDraw
    private val knobShaderMatrix = Matrix()
    private var knobBezelIdleShader: LinearGradient? = null
    private var knobBezelPressedShader: LinearGradient? = null
    private var capFillIdleShader: LinearGradient? = null
    private var capFillPressedShader: LinearGradient? = null

    // Dynamic knob displacement & touch state
    private var knobOffsetX = 0f
    private var knobOffsetY = 0f
    private var dragOriginX = 0f
    private var dragOriginY = 0f
    private var isKnobPressed = false
    private var hasLeftCenter = false
    private var longPressFired = false
    private var activeDirection: Direction? = null
    private var returnAnimator: ValueAnimator? = null

    // Paints (pre-allocated to avoid allocations inside onDraw)
    private val outerCollarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val outerCollarBevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val wellFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val wellInnerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = "#101012".toColorInt()
    }
    private val tickInactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(2f)
        color = "#454547".toColorInt()
    }
    private val tickActiveGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(5f)
        color = "#4DFFFFFF".toColorInt()
    }
    private val tickActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(2.5f)
        color = Color.WHITE
    }
    private val knobShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = "#99000000".toColorInt()
    }
    private val knobBezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val knobBezelEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
    }
    private val knobGroovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
        color = "#151517".toColorInt()
    }
    private val capFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val capRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(1.8f)
        color = chevronIdleColor
    }
    private val chevronPath = Path()

    private val longPressRunnable = Runnable {
        if (isKnobPressed && !hasLeftCenter) {
            longPressFired = true
            listener?.onOkLongPressTriggered()
            invalidate()
        }
    }

    private val repeatRunnable = object : Runnable {
        override fun run() {
            val dir = activeDirection ?: return
            if (!isKnobPressed) return
            listener?.onDirectionStep(dir)
            postDelayed(this, REPEAT_INTERVAL_MS)
        }
    }

    private fun dp(value: Float): Float = value * density

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f
        val minDim = minOf(w, h).toFloat()

        // Concentric layers matching the reference wheel
        outerCollarRadius = (minDim / 2f) - dp(2f)
        wellRadius = outerCollarRadius * 0.80f
        knobRadius = wellRadius * 0.64f
        capRadius = knobRadius * 0.78f
        maxTravelRadius = (wellRadius - knobRadius - dp(3f)).coerceAtLeast(dp(14f))
        deadzoneRadius = max(touchSlop * 0.95f, maxTravelRadius * 0.34f)

        outerCollarPaint.shader = LinearGradient(
            centerX,
            centerY - outerCollarRadius,
            centerX,
            centerY + outerCollarRadius,
            intArrayOf(
                "#202022".toColorInt(),
                "#252527".toColorInt(),
                "#353537".toColorInt()
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )

        outerCollarBevelPaint.shader = LinearGradient(
            centerX,
            centerY - outerCollarRadius,
            centerX,
            centerY + outerCollarRadius,
            intArrayOf(
                "#5C5C5E".toColorInt(),
                "#2C2C2E".toColorInt(),
                "#18181A".toColorInt()
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )

        wellFillPaint.shader = RadialGradient(
            centerX,
            centerY,
            wellRadius,
            intArrayOf(
                "#18181A".toColorInt(),
                "#141416".toColorInt(),
                "#0F0F11".toColorInt()
            ),
            floatArrayOf(0f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )

        knobBezelIdleShader = LinearGradient(
            0f,
            -knobRadius,
            0f,
            knobRadius,
            "#545456".toColorInt(),
            "#242426".toColorInt(),
            Shader.TileMode.CLAMP
        )
        knobBezelPressedShader = LinearGradient(
            0f,
            -knobRadius,
            0f,
            knobRadius,
            "#444446".toColorInt(),
            "#1D1D1F".toColorInt(),
            Shader.TileMode.CLAMP
        )

        capFillIdleShader = LinearGradient(
            0f,
            -capRadius,
            0f,
            capRadius,
            intArrayOf(
                "#29292B".toColorInt(),
                "#353537".toColorInt(),
                "#414143".toColorInt()
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        capFillPressedShader = LinearGradient(
            0f,
            -capRadius,
            0f,
            capRadius,
            intArrayOf(
                "#242426".toColorInt(),
                "#2F2F31".toColorInt(),
                "#38383A".toColorInt()
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )

        val tickRadius = wellRadius + dp(3.5f)
        rimArcRect.set(
            centerX - tickRadius,
            centerY - tickRadius,
            centerX + tickRadius,
            centerY + tickRadius
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (wellRadius <= 0f) return

        // 1. Recessed collar ring & deep circular well
        canvas.drawCircle(centerX, centerY, outerCollarRadius, outerCollarPaint)
        canvas.drawCircle(centerX, centerY, outerCollarRadius, outerCollarBevelPaint)

        canvas.drawCircle(centerX, centerY, wellRadius, wellFillPaint)
        canvas.drawCircle(centerX, centerY, wellRadius, wellInnerShadowPaint)

        // 2. Subtle directional ticks along the well collar
        drawRimTick(canvas, Direction.UP, -104f, 28f)
        drawRimTick(canvas, Direction.RIGHT, -14f, 28f)
        drawRimTick(canvas, Direction.DOWN, 76f, 28f)
        drawRimTick(canvas, Direction.LEFT, 166f, 28f)

        // 3. Movable thumb-stick knob with stepped bezel + satin cap
        val kx = centerX + knobOffsetX
        val ky = centerY + knobOffsetY
        knobShaderMatrix.setTranslate(kx, ky)

        // Soft cast shadow inside the well
        canvas.drawCircle(
            kx + knobOffsetX * 0.08f,
            ky + dp(3f) + knobOffsetY * 0.08f,
            knobRadius + dp(1f),
            knobShadowPaint
        )

        // Outer stepped bezel of the knob
        val bezelShader = if (isKnobPressed) knobBezelPressedShader else knobBezelIdleShader
        bezelShader?.setLocalMatrix(knobShaderMatrix)
        knobBezelPaint.shader = bezelShader
        canvas.drawCircle(kx, ky, knobRadius, knobBezelPaint)

        knobBezelEdgePaint.color = when {
            longPressFired || activeDirection != null -> bezelEdgeActiveColor
            isKnobPressed -> bezelEdgePressedColor
            else -> bezelEdgeIdleColor
        }
        canvas.drawCircle(kx, ky, knobRadius, knobBezelEdgePaint)

        // Inner raised thumb cap separated by a dark groove
        val capShader = if (isKnobPressed) capFillPressedShader else capFillIdleShader
        capShader?.setLocalMatrix(knobShaderMatrix)
        capFillPaint.shader = capShader
        canvas.drawCircle(kx, ky, capRadius, capFillPaint)

        capRimPaint.color = if (isKnobPressed) capRimPressedColor else capRimIdleColor
        canvas.drawCircle(kx, ky, capRadius, capRimPaint)
        canvas.drawCircle(kx, ky, capRadius + dp(1.2f), knobGroovePaint)

        // 4. Four subtle mini chevron arrowheads (^ v < >) inside the thumb cap
        val chevronDist = capRadius * 0.66f
        drawKnobChevron(canvas, kx, ky - chevronDist, Direction.UP)
        drawKnobChevron(canvas, kx, ky + chevronDist, Direction.DOWN)
        drawKnobChevron(canvas, kx - chevronDist, ky, Direction.LEFT)
        drawKnobChevron(canvas, kx + chevronDist, ky, Direction.RIGHT)
    }

    private fun drawKnobChevron(canvas: Canvas, cx: Float, cy: Float, dir: Direction) {
        val armW = dp(3.1f)
        val armH = dp(1.9f)
        chevronPath.reset()
        when (dir) {
            Direction.UP -> {
                chevronPath.moveTo(cx - armW, cy + armH)
                chevronPath.lineTo(cx, cy - armH)
                chevronPath.lineTo(cx + armW, cy + armH)
            }
            Direction.DOWN -> {
                chevronPath.moveTo(cx - armW, cy - armH)
                chevronPath.lineTo(cx, cy + armH)
                chevronPath.lineTo(cx + armW, cy - armH)
            }
            Direction.LEFT -> {
                chevronPath.moveTo(cx + armH, cy - armW)
                chevronPath.lineTo(cx - armH, cy)
                chevronPath.lineTo(cx + armH, cy + armW)
            }
            Direction.RIGHT -> {
                chevronPath.moveTo(cx - armH, cy - armW)
                chevronPath.lineTo(cx + armH, cy)
                chevronPath.lineTo(cx - armH, cy + armW)
            }
        }
        chevronPaint.color = when {
            activeDirection == dir -> Color.WHITE
            isKnobPressed -> chevronPressedColor
            else -> chevronIdleColor
        }
        canvas.drawPath(chevronPath, chevronPaint)
    }

    private fun drawRimTick(canvas: Canvas, direction: Direction, startAngle: Float, sweepAngle: Float) {
        if (activeDirection == direction) {
            canvas.drawArc(rimArcRect, startAngle, sweepAngle, false, tickActiveGlowPaint)
            canvas.drawArc(rimArcRect, startAngle, sweepAngle, false, tickActivePaint)
        } else {
            canvas.drawArc(rimArcRect, startAngle, sweepAngle, false, tickInactivePaint)
        }
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                returnAnimator?.cancel()
                removeCallbacks(longPressRunnable)
                removeCallbacks(repeatRunnable)

                isKnobPressed = true
                hasLeftCenter = false
                longPressFired = false
                activeDirection = null

                val distFromCenter = hypot((event.x - centerX).toDouble(), (event.y - centerY).toDouble()).toFloat()
                if (distFromCenter <= knobRadius + dp(6f)) {
                    dragOriginX = event.x
                    dragOriginY = event.y
                    knobOffsetX = 0f
                    knobOffsetY = 0f
                } else {
                    dragOriginX = centerX
                    dragOriginY = centerY
                    updateKnobPosition(event.x - dragOriginX, event.y - dragOriginY)
                }

                postDelayed(longPressRunnable, LONG_PRESS_TIMEOUT_MS)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isKnobPressed) return false
                updateKnobPosition(event.x - dragOriginX, event.y - dragOriginY)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isKnobPressed) return false
                val wasLongPress = longPressFired
                val stayedInCenter = !hasLeftCenter
                finishTouchInteraction()
                if (wasLongPress) {
                    listener?.onOkLongPressReleased()
                } else if (stayedInCenter) {
                    listener?.onOkTap()
                    performClick()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (!isKnobPressed) return false
                val wasLongPress = longPressFired
                finishTouchInteraction()
                if (wasLongPress) {
                    listener?.onOkLongPressReleased()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateKnobPosition(rawDx: Float, rawDy: Float) {
        val dist = hypot(rawDx.toDouble(), rawDy.toDouble()).toFloat()
        if (dist > maxTravelRadius && dist > 0f) {
            val scale = maxTravelRadius / dist
            knobOffsetX = rawDx * scale
            knobOffsetY = rawDy * scale
        } else {
            knobOffsetX = rawDx
            knobOffsetY = rawDy
        }

        val clampedDist = hypot(knobOffsetX.toDouble(), knobOffsetY.toDouble()).toFloat()
        if (!hasLeftCenter && clampedDist >= deadzoneRadius) {
            hasLeftCenter = true
            removeCallbacks(longPressRunnable)
        }

        val exitThreshold = deadzoneRadius * 0.85f
        if (activeDirection != null && clampedDist < exitThreshold) {
            activeDirection = null
            removeCallbacks(repeatRunnable)
            return
        }

        if (clampedDist >= deadzoneRadius && !longPressFired) {
            val nextDirection = resolveCardinalDirection(knobOffsetX, knobOffsetY)
            if (nextDirection != activeDirection) {
                activeDirection = nextDirection
                removeCallbacks(repeatRunnable)
                listener?.onDirectionStep(nextDirection)
                postDelayed(repeatRunnable, INITIAL_REPEAT_DELAY_MS)
            }
        }
    }

    private fun resolveCardinalDirection(dx: Float, dy: Float): Direction {
        val current = activeDirection
        val absX = abs(dx)
        val absY = abs(dy)

        if (current == Direction.LEFT || current == Direction.RIGHT) {
            if (absY <= absX * 1.18f) {
                return if (dx >= 0f) Direction.RIGHT else Direction.LEFT
            }
        } else if (current == Direction.UP || current == Direction.DOWN) {
            if (absX <= absY * 1.18f) {
                return if (dy >= 0f) Direction.DOWN else Direction.UP
            }
        }

        return if (absX > absY) {
            if (dx >= 0f) Direction.RIGHT else Direction.LEFT
        } else {
            if (dy >= 0f) Direction.DOWN else Direction.UP
        }
    }

    private fun finishTouchInteraction() {
        parent?.requestDisallowInterceptTouchEvent(false)
        isKnobPressed = false
        hasLeftCenter = false
        longPressFired = false
        activeDirection = null
        removeCallbacks(longPressRunnable)
        removeCallbacks(repeatRunnable)
        animateKnobBackToCenter()
    }

    private fun animateKnobBackToCenter() {
        returnAnimator?.cancel()
        if (knobOffsetX == 0f && knobOffsetY == 0f) {
            invalidate()
            return
        }
        val holderX = PropertyValuesHolder.ofFloat("x", knobOffsetX, 0f)
        val holderY = PropertyValuesHolder.ofFloat("y", knobOffsetY, 0f)
        returnAnimator = ValueAnimator.ofPropertyValuesHolder(holderX, holderY).apply {
            duration = RETURN_ANIM_DURATION_MS
            interpolator = OvershootInterpolator(1.05f)
            addUpdateListener { anim ->
                knobOffsetX = anim.getAnimatedValue("x") as Float
                knobOffsetY = anim.getAnimatedValue("y") as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(longPressRunnable)
        removeCallbacks(repeatRunnable)
        returnAnimator?.cancel()
    }
}
