package com.example.quincyedgepaced.util


import android.graphics.RectF


fun RectF.short(): String = "[${"%.1f".format(left)},${"%.1f".format(top)} ${"%.1f".format(right)},${"%.1f".format(bottom)}]"