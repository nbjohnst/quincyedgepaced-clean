package com.example.quincyedgepaced.debug

object DebugConfig {
    enum class DecoderMode { A_ROWMAJ_8400x5, B_CHFIRST_5x8400 }
    enum class ScaleMode { AUTO, PIXELS, NORMALIZED }
    var decoderMode = DecoderMode.A_ROWMAJ_8400x5
    var scaleMode   = ScaleMode.AUTO

    var applyActivations = false           // try true if raw numbers look off
    var nmsEnabled = true
    var confThreshold = 0.01f              // start low to “see everything”
    var iouThreshold  = 0.50f

    var dumpOnce = true                    // print shape/mins/maxes/sample rows once
    var sampleRows = 5                     // random anchors to dump
    var centerDotsCount = 20               // top-K dots to paint regardless of validity
    var mockEnabled = false                // flip to true to prove overlay + mapping
}
