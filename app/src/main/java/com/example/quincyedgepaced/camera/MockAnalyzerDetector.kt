package com.example.quincyedgepaced.camera

import android.graphics.Bitmap

class MockAnalyzerDetector : ImageAnalyzer.Detector {
    override fun detectOnModelBitmap(modelBitmap: Bitmap): List<ImageAnalyzer.Detector.NormDet> {
        return emptyList()
    }
}
