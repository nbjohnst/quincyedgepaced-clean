package com.example.quincyedgepaced.config

object VisDebug {
    @JvmStatic var minConfidence = 0.05f   // try 0.01f to “see the noise”
    @JvmStatic var nmsIou = 0.50f
    @JvmStatic var strokeWidthPx = 6f      // make boxes thicker

    @JvmStatic var lowBandMax  = 0.10f     // 0–10%  -> RED
    @JvmStatic var midBandMax  = 0.40f     // 10–40% -> YELLOW
}
