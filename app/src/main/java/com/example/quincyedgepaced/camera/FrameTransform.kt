package com.example.quincyedgepaced.camera

data class FrameTransform(
    val modelW: Int,
    val modelH: Int,
    val scale: Float,
    val dx: Float,
    val dy: Float,
    val rotationDeg: Int = 0
)
