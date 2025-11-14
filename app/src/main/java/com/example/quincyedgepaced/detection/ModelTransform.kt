package com.example.quincyedgepaced.detection

/**
 * Recorded when the upright analysis bitmap is letterboxed into the square model buffer.
 *
 * scale : analysis_px → model_px scale factor used when drawing into the model buffer
 * dx, dy: left/top offsets (letterbox margins) in *model* pixels
 * srcW/H: original upright analysis bitmap size in pixels
 */
data class ModelTransform(
    val scale: Float,
    val dx: Float,
    val dy: Float,
    val srcW: Int,
    val srcH: Int
)
