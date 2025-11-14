package com.example.quincyedgepaced.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

class ConfidenceLegendView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * resources.displayMetrics.scaledDensity
        setShadowLayer(3f, 0f, 0f, Color.BLACK)
    }
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * d
    }
    private val dashed = DashPathEffect(floatArrayOf(10f * d, 7f * d), 0f)

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        // small badge
        val w = (160f * d).toInt()
        val h = (64f * d).toInt()
        setMeasuredDimension(w, h)
        // Tip: make it GONE in XML if you don’t want it.
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val pad = 6f * d
        var y = pad + 8f * d
        val lineH = 18f * d
        val left = pad
        val rect = RectF(left, y - 10f * d, left + 28f * d, y + 6f * d)

        fun row(color: Int, dashedOn: Boolean, label: String) {
            box.color = color
            box.pathEffect = if (dashedOn) dashed else null
            rect.offsetTo(left, y - 10f * d)
            c.drawRect(rect, box)
            c.drawText(label, rect.right + 8f * d, y + 2f * d, text)
            y += lineH
        }

        row(Color.parseColor("#2ECC71"), false, "≥40% High")
        row(Color.parseColor("#FFC107"), false, "10–40% Mid")
        row(Color.parseColor("#FF4444"), true,  "<10% Low")
    }
}
