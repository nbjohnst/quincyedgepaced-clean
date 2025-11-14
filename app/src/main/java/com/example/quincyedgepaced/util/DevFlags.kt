package com.example.quincyedgepaced.util

import com.example.quincyedgepaced.BuildConfig

object DevFlags {

    /** Master switch. True in debug builds; flip at runtime if needed. */
    @Volatile var LOG_ENABLED: Boolean = BuildConfig.DEBUG

    /** Extra-noisy logs (per-box prints, matrices, etc.). */
    @Volatile var LOG_VERBOSE: Boolean = BuildConfig.DEBUG

    /** Write small JSON lines (per-frame) to app files dir. */
    @Volatile var DUMP_JSON: Boolean = true          // ✅ ENABLED for frame tracing

    /** Optionally dump model/still bitmaps to files dir (heavy). */
    @Volatile var DUMP_BITMAPS: Boolean = false       // keep off unless testing full dumps

    /** Save tiny PNG thumbnails for model-in / mapped overlay on live frames. */
    @Volatile var SAVE_DEBUG_THUMBS: Boolean = true   // ✅ ENABLED for visual debug

    /** Log / dump only every Nth frame to reduce noise. */
    @Volatile var LOG_EVERY_N: Int = 1                // ✅ full trace for bring-up; raise later (e.g., 10–30)

    /**
     * Minimum log level filter.
     * This is what App.kt should set:
     *   DevFlags.MIN_LEVEL = if (BuildConfig.DEBUG) QLog.Level.D else QLog.Level.W
     */
    @Volatile var MIN_LEVEL: QLog.Level = QLog.Level.D
}
