package com.example

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

class VoiceOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Mode {
        IDLE,
        LISTENING,
        PROCESSING,
        SPEAKING,
        ERROR
    }

    private var mode: Mode = Mode.IDLE
    private var animPhase: Float = 0f
    private var targetRms: Float = 0f
    private var smoothedRms: Float = 0f

    private val barWeights = floatArrayOf(0.45f, 0.72f, 0.92f, 1.0f, 0.92f, 0.72f, 0.45f)
    private val barPhaseOffsets = floatArrayOf(0f, 0.7f, 1.4f, 2.1f, 2.8f, 3.5f, 4.2f)

    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val coreFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#0B162C")
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val arcBounds = RectF()
    private val barRect = RectF()

    private var animator: ValueAnimator? = null

    fun setMode(newMode: Mode) {
        if (mode != newMode) {
            mode = newMode
            if (newMode != Mode.LISTENING) {
                targetRms = 0f
            }
            invalidate()
        }
    }

    fun updateRmsDb(rmsDb: Float) {
        // Android SpeechRecognizer rmsDb typically ranges from -2f to 10f
        targetRms = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimator()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        animator = null
    }

    private fun startAnimator() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
            duration = 2400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                animPhase = va.animatedValue as Float
                smoothedRms += (targetRms - smoothedRms) * 0.22f
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val minDim = minOf(width, height).toFloat()
        if (minDim <= 0f) return

        val accentColor = when (mode) {
            Mode.IDLE -> Color.parseColor("#00E5FF")
            Mode.LISTENING -> Color.parseColor("#00E5FF")
            Mode.PROCESSING -> Color.parseColor("#38BDF8")
            Mode.SPEAKING -> Color.parseColor("#10B981")
            Mode.ERROR -> Color.parseColor("#F43F5E")
        }

        val pulse = (sin(animPhase.toDouble()).toFloat() + 1f) * 0.5f
        val energy = when (mode) {
            Mode.LISTENING -> 0.35f + smoothedRms * 0.65f
            Mode.SPEAKING -> 0.45f + pulse * 0.35f
            Mode.PROCESSING -> 0.5f
            Mode.ERROR -> 0.3f
            Mode.IDLE -> 0.14f + pulse * 0.08f
        }

        val baseRadius = minDim * 0.30f
        val auraRadius = minDim * (0.42f + energy * 0.07f)

        // 1. Radial Luminous Aura
        val auraAlpha = (46 + energy * 68).toInt().coerceIn(30, 125)
        auraPaint.shader = RadialGradient(
            cx,
            cy,
            auraRadius,
            intArrayOf(
                Color.argb(auraAlpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                Color.argb(0, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            ),
            floatArrayOf(0.25f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraRadius, auraPaint)

        // 2. Expanding Concentric Listening / Speaking Ripples
        if (mode == Mode.LISTENING || mode == Mode.SPEAKING) {
            val t1 = (animPhase / (2.0 * PI).toFloat()) % 1f
            val t2 = (t1 + 0.5f) % 1f
            drawRipple(canvas, cx, cy, baseRadius, minDim * 0.48f, t1, accentColor)
            drawRipple(canvas, cx, cy, baseRadius, minDim * 0.48f, t2, accentColor)
        } else {
            // Subtle static outer halo ring
            ripplePaint.color = Color.argb(
                (45 + pulse * 35).toInt(),
                Color.red(accentColor),
                Color.green(accentColor),
                Color.blue(accentColor)
            )
            ripplePaint.strokeWidth = minDim * 0.01f
            canvas.drawCircle(cx, cy, baseRadius * (1.16f + pulse * 0.04f), ripplePaint)
        }

        // 3. Dark Glass Core Disc
        val coreRadius = baseRadius * (1f + if (mode == Mode.LISTENING) smoothedRms * 0.07f else pulse * 0.025f)
        canvas.drawCircle(cx, cy, coreRadius, coreFillPaint)

        // 4. Primary Luminous Outer Ring
        ringPaint.color = accentColor
        ringPaint.strokeWidth = minDim * 0.022f
        canvas.drawCircle(cx, cy, coreRadius, ringPaint)

        // 5. Rotating Telemetry Sweep during PROCESSING
        if (mode == Mode.PROCESSING) {
            val sweepRadius = coreRadius * 1.15f
            arcBounds.set(cx - sweepRadius, cy - sweepRadius, cx + sweepRadius, cy + sweepRadius)
            arcPaint.color = accentColor
            arcPaint.strokeWidth = minDim * 0.018f
            val startAngle = Math.toDegrees(animPhase.toDouble()).toFloat() * 2f
            canvas.drawArc(arcBounds, startAngle, 95f, false, arcPaint)
            canvas.drawArc(arcBounds, startAngle + 180f, 65f, false, arcPaint)
        }

        // 6. Seven Animated Vertical Soundwave Bars inside Core
        val barCount = barWeights.size
        val barWidth = coreRadius * 0.115f
        val barGap = coreRadius * 0.095f
        val totalWidth = barCount * barWidth + (barCount - 1) * barGap
        val startX = cx - totalWidth / 2f
        val maxBarHeight = coreRadius * 0.96f
        val minBarHeight = coreRadius * 0.18f

        barPaint.color = accentColor
        for (i in 0 until barCount) {
            val wave = (sin((animPhase * (if (mode == Mode.LISTENING) 3.0f else 1.5f) + barPhaseOffsets[i]).toDouble()).toFloat() + 1f) * 0.5f
            val heightFraction = when (mode) {
                Mode.LISTENING -> (0.22f + (0.35f + smoothedRms * 0.65f) * wave * barWeights[i]).coerceIn(0.16f, 1f)
                Mode.SPEAKING -> (0.20f + 0.65f * wave * barWeights[i]).coerceIn(0.16f, 0.95f)
                Mode.PROCESSING -> (0.20f + 0.45f * wave * barWeights[i]).coerceIn(0.18f, 0.72f)
                Mode.ERROR -> 0.25f * barWeights[i]
                Mode.IDLE -> (0.18f + 0.24f * wave * barWeights[i]).coerceIn(0.16f, 0.52f)
            }
            val bh = minBarHeight + (maxBarHeight - minBarHeight) * heightFraction
            val left = startX + i * (barWidth + barGap)
            val top = cy - bh / 2f
            barRect.set(left, top, left + barWidth, top + bh)
            canvas.drawRoundRect(barRect, barWidth / 2f, barWidth / 2f, barPaint)
        }
    }

    private fun drawRipple(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        startRadius: Float,
        maxRadius: Float,
        progress: Float,
        color: Int
    ) {
        val r = startRadius + (maxRadius - startRadius) * progress
        val alpha = ((1f - progress) * 140f).toInt().coerceIn(0, 140)
        ripplePaint.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
        ripplePaint.strokeWidth = (1f - progress * 0.6f) * 4f
        canvas.drawCircle(cx, cy, r, ripplePaint)
    }
}
