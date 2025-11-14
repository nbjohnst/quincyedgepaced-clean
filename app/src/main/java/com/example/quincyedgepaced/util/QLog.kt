package com.example.quincyedgepaced.util

import android.os.SystemClock
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * Lightweight, chunk-safe logger with sampling, timing, and frame-scoped helpers.
 * Reads switches from DevFlags at call time.
 *
 * Tags you can filter by in Logcat: QPIPE, QPREP, QYOLO, QDECODE, QMAP, QOVER, QERR
 */
object QLog {
    // Canonical tags
    const val PIPE  = "QPIPE"
    const val PREP  = "QPREP"
    const val YOLO  = "QYOLO"
    const val DECODE= "QDECODE"
    const val MAP   = "QMAP"
    const val OVER  = "QOVER"
    const val ERR   = "QERR"

    enum class Level { V, D, I, W, E }

    // -------- Public inline API (safe to inline across modules) --------------
    inline fun v(tag: String, crossinline msg: () -> String) =
        log(Level.V, tag, null, msg)
    inline fun d(tag: String, crossinline msg: () -> String) =
        log(Level.D, tag, null, msg)
    inline fun i(tag: String, crossinline msg: () -> String) =
        log(Level.I, tag, null, msg)
    inline fun w(tag: String, crossinline msg: () -> String) =
        log(Level.W, tag, null, msg)
    inline fun e(tag: String, tr: Throwable? = null, crossinline msg: () -> String) =
        log(Level.E, tag, tr, msg)

    // time/thread flavored
    inline fun t(level: Level, tag: String, crossinline msg: () -> String) =
        log(level, tag, null) { "[${now()} ${threadName()}] ${msg()}" }

    // frame-scoped
    inline fun f(level: Level, tag: String, frameId: Long, crossinline msg: () -> String) =
        log(level, tag, null) { "#$frameId ${msg()}" }

    // measure a block
    inline fun <T> dt(level: Level, tag: String, label: String, block: () -> T): T {
        val t0 = SystemClock.elapsedRealtimeNanos()
        try { return block() } finally {
            val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            log(level, tag, null) { "$label dt=${"%.2f".format(ms)}ms" }
        }
    }

    // sampling helpers
    @PublishedApi internal val onceKeys = ConcurrentHashMap<String, Boolean>()
    inline fun once(tag: String, key: String, crossinline msg: () -> String) {
        if (onceKeys.putIfAbsent("$tag::$key", true) == null) {
            d(tag, msg)
        }
    }
    inline fun every(n: Int, counter: Int, tag: String, crossinline msg: () -> String) {
        if (n <= 1 || counter % n == 0) d(tag, msg)
    }

    // -------- Core (exposed to inline via @PublishedApi) ---------------------
    @PublishedApi internal inline fun log(
        level: Level,
        tag: String,
        tr: Throwable?,
        crossinline msg: () -> String
    ) {
        if (!DevFlags.LOG_ENABLED || level.ordinal < DevFlags.MIN_LEVEL.ordinal) return
        val text = msg()
        // chunk to avoid ~4k trim
        val CHUNK = 3900
        var i = 0
        val len = text.length
        if (len == 0) { emit(level, tag, "", tr); return }
        while (i < len) {
            val end = min(i + CHUNK, len)
            val part = text.substring(i, end)
            emit(level, tag, part, if (end == len) tr else null)
            i = end
        }
    }

    @PublishedApi internal fun emit(level: Level, tag: String, text: String, tr: Throwable?) {
        when (level) {
            Level.V -> if (tr != null) Log.v(tag, text, tr) else Log.v(tag, text)
            Level.D -> if (tr != null) Log.d(tag, text, tr) else Log.d(tag, text)
            Level.I -> if (tr != null) Log.i(tag, text, tr) else Log.i(tag, text)
            Level.W -> if (tr != null) Log.w(tag, text, tr) else Log.w(tag, text)
            Level.E -> if (tr != null) Log.e(tag, text, tr) else Log.e(tag, text)
        }
    }

    // -------- Utilities visible to inline API --------------------------------
    @PublishedApi internal fun threadName(): String = Thread.currentThread().name
    @PublishedApi internal fun now(): String =
        SimpleDateFormat("HH:mm:ss.SSS").format(Date(System.currentTimeMillis()))
}
