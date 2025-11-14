package com.example.quincyedgepaced

import android.app.Application
import com.example.quincyedgepaced.util.DevFlags
import com.example.quincyedgepaced.util.QLog

class App : Application() {
    override fun onCreate() {
        super.onCreate()

        // Base flags from build type
        DevFlags.LOG_ENABLED = BuildConfig.DEBUG
        DevFlags.LOG_VERBOSE = BuildConfig.DEBUG
        DevFlags.MIN_LEVEL   = if (BuildConfig.DEBUG) QLog.Level.D else QLog.Level.W

        // Sensible throttles for release
        if (!BuildConfig.DEBUG) {
            DevFlags.LOG_EVERY_N = 20
            DevFlags.SAVE_DEBUG_THUMBS = false
            DevFlags.DUMP_JSON = false
            DevFlags.DUMP_BITMAPS = false
        }

        // If QLog exposes no init/setters, it should read DevFlags at call time.
        // (Nothing else needed here.)
    }
}
