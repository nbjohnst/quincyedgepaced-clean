package com.example.quincyedgepaced.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class SessionState(
    val site: String,
    val line: String,
    val facade: FacadeSide,
    val deviceLabel: String,
    val dayCounter: Int,
    val captureSeq: Long
) : Parcelable
