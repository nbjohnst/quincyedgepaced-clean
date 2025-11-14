package com.example.quincyedgepaced.ml

import android.content.Context
import android.util.Log
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil

class YoloModelInspector(context: Context, asset: String = "yolo_quincy_fp16.tflite") : AutoCloseable {
    private val interpreter = Interpreter(FileUtil.loadMappedFile(context, asset))
    fun log() {
        repeat(interpreter.outputTensorCount) { i ->
            val t = interpreter.getOutputTensor(i)
            Log.d("YOLO", "out#$i shape=${t.shape().contentToString()} type=${t.dataType()}")
        }
    }
    override fun close() { interpreter.close() }
}
