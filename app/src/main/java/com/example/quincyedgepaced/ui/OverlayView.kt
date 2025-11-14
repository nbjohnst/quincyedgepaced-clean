package com.example.quincyedgepaced.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.max
import com.example.quincyedgepaced.util.QLog
import com.example.quincyedgepaced.util.DevFlags

class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    sealed class Item {
        data class Box(
            val rect: RectF,
            val label: String?,
            val score: Float?,
            val color: Int? = null,
            val fill: Boolean = true
        ) : Item()
    }

    private val boxes = ArrayList<Item.Box>()

    // style
    private var lowBandMax = 0.25f
    private var midBandMax = 0.60f
    private var strokePx   = 8f * resources.displayMetrics.density

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        // Use SP via TypedValue instead of deprecated scaledDensity math
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            14f,
            resources.displayMetrics
        )
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val textBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        alpha = 160
        style = Paint.Style.FILL
    }

    fun applyStyle(lowBandMax: Float, midBandMax: Float, strokeDp: Float) {
        this.lowBandMax = lowBandMax.coerceIn(0f, 1f)
        this.midBandMax = midBandMax.coerceIn(0f, 1f)
        this.strokePx   = strokeDp * resources.displayMetrics.density
        strokePaint.strokeWidth = strokePx
        invalidate()
    }

    fun setItems(items: List<Item>) {
        boxes.clear()
        for (it in items) if (it is Item.Box) boxes += it
        QLog.d("QOVER") { "overlay:setItems count=${boxes.size}" }
        invalidate()
    }

    // Optional convenience
    fun clear() = setItems(emptyList())

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val cb = canvas.clipBounds
        if (DevFlags.LOG_VERBOSE) {
            QLog.d("QOVER") {
                "overlay:onDraw canvas=${cb.width()}x${cb.height()} view=${width}x${height} items=${boxes.size}"
            }
        }

        if (boxes.isEmpty()) return

        for (b in boxes) {
            val conf = (b.score ?: 0f).coerceIn(0f, 1f)
            val color = b.color ?: when {
                conf <= lowBandMax -> Color.YELLOW
                conf <= midBandMax -> Color.CYAN
                else               -> Color.GREEN
            }
            strokePaint.color = color
            fillPaint.color = (color and 0x00FFFFFF) or (0x33 shl 24) // ~20% alpha

            if (b.fill) canvas.drawRect(b.rect, fillPaint)
            canvas.drawRect(b.rect, strokePaint)

            val label = b.label ?: ""
            if (label.isNotEmpty()) {
                val text = if (b.score != null) "$label ${"%.2f".format(conf)}" else label
                val pad = 6f * resources.displayMetrics.density
                val tw = textPaint.measureText(text)
                val th = textPaint.fontMetrics.run { bottom - top }
                val bg = RectF(
                    b.rect.left,
                    max(0f, b.rect.top - th - pad * 2),
                    b.rect.left + tw + pad * 2,
                    b.rect.top
                )
                canvas.drawRoundRect(bg, 8f, 8f, textBgPaint)
                canvas.drawText(text, bg.left + pad, bg.bottom - pad, textPaint)
            }
        }
    }
}
