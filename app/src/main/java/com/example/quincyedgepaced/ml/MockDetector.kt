package com.example.quincyedgepaced.ml

import android.graphics.Bitmap
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.system.measureTimeMillis

/**
 * Mock detector that always emits a 'unit' and a 'load_tag' in MODEL space (640x640),
 * using valid LTRB RectF boxes so your overlay will draw even if the real model is silent.
 */
class MockDetector(
    private val emit: Boolean = true,
    private val modelW: Int = 640,
    private val modelH: Int = 640
) : Detector {

    override fun detect(bitmap: Bitmap): Detector.Result {
        val dets = mutableListOf<Detector.Det>()
        val elapsed = measureTimeMillis {
            if (emit) {
                // Unit — centered, fairly big
                dets += Detector.Det(
                    cls = 0,
                    score = 0.92f,
                    // Your Det uses the parameter name `boxCxCyWh`
                    boxCxCyWh = ltrbFromCxCyWh(
                        cx = modelW * 0.50f,
                        cy = modelH * 0.55f,
                        w  = modelW * 0.55f,
                        h  = modelH * 0.40f,
                        maxW = modelW.toFloat(),
                        maxH = modelH.toFloat()
                    )
                )
                // Load tag — bottom-right quadrant
                dets += Detector.Det(
                    cls = 1,
                    score = 0.88f,
                    boxCxCyWh = ltrbFromCxCyWh(
                        cx = modelW * 0.74f,
                        cy = modelH * 0.74f,
                        w  = modelW * 0.25f,
                        h  = modelH * 0.18f,
                        maxW = modelW.toFloat(),
                        maxH = modelH.toFloat()
                    )
                )
            }
        }
        // Result expects `inferenceMs`
        return Detector.Result(dets = dets, inferenceMs = elapsed)
    }

    override fun labelOf(cls: Int) = when (cls) {
        0 -> "unit"
        1 -> "load_tag"
        else -> "cls_$cls"
    }

    /** Build a clamped, valid LTRB RectF from (cx,cy,w,h) in model space. */
    private fun ltrbFromCxCyWh(
        cx: Float, cy: Float, w: Float, h: Float, maxW: Float, maxH: Float
    ): RectF {
        val l = max(0f, cx - w / 2f)
        val t = max(0f, cy - h / 2f)
        val r = min(maxW, cx + w / 2f)
        val b = min(maxH, cy + h / 2f)
        return RectF(min(l, r), min(t, b), max(l, r), max(t, b))
    }
}
