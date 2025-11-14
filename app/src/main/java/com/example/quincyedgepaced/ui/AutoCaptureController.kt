package com.example.quincyedgepaced.ui

import android.os.Handler
import android.os.Looper

/**
 * Schedules auto-captures based on freshness + gate checks.
 *
 * Supports two ways of driving it:
 *  1) Polling (the default): we call the lambdas periodically on the main thread.
 *  2) Push: call onAnalysisTick(fresh, inflight, gateOk) from your analyzer callback.
 *
 * API is backwards compatible with the original version.
 */
class AutoCaptureController(
    private val isEnabled: () -> Boolean,
    private val isInflight: () -> Boolean,
    private val isFresh: () -> Boolean,
    private val gateCheck: () -> Boolean,
    private val intervalMs: () -> Long,
    private val onTrigger: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())

    // Internal state
    private var running = false
    private var gateStreak = 0
    private val requiredGateStreak = 2         // tiny debounce against flapping gates
    private val pollBackoffMs = 200L           // retry cadence when not ready
    private val minTickMs = 120L               // avoid ultra-tight loops

    private val tick = object : Runnable {
        override fun run() {
            if (!running || !isEnabled()) return
            try {
                val fresh = isFresh()
                val inflight = isInflight()
                val gateOk = gateCheck()

                if (!fresh || inflight) {
                    gateStreak = 0
                    handler.postDelayed(this, pollBackoffMs)
                    return
                }

                if (gateOk) {
                    gateStreak++
                    if (gateStreak >= requiredGateStreak) {
                        gateStreak = 0
                        onTrigger()
                        // Do NOT immediately re-schedule; MainActivity should call scheduleNext(...)
                        return
                    }
                } else {
                    gateStreak = 0
                }

                handler.postDelayed(this, pollBackoffMs)
            } catch (_: Throwable) {
                // If a provider throws, don't kill the loop; try again soon.
                handler.postDelayed(this, pollBackoffMs)
            }
        }
    }

    /** Start polling loop (no-op if already running). */
    fun start() {
        if (running) return
        running = true
        // Start quickly but not in a tight loop.
        handler.postDelayed(tick, minTickMs)
    }

    /** Stop any scheduled callbacks. */
    fun stop() {
        running = false
        gateStreak = 0
        handler.removeCallbacks(tick)
    }

    /** Convenience: schedule next run after the configured interval. */
    fun scheduleNext() {
        scheduleNext(intervalMs())
    }

    /** Schedule next run after an explicit delay (used post-capture). */
    fun scheduleNext(delayMs: Long) {
        if (!isEnabled()) return
        stop()
        running = true
        handler.postDelayed(tick, delayMs.coerceAtLeast(minTickMs))
    }

    /**
     * Optional push-driven path: call this from your analyzer callback
     * with the latest state. If ready, we trigger immediately; otherwise
     * we arm a short retry.
     */
    fun onAnalysisTick(fresh: Boolean, inflight: Boolean, gateOk: Boolean) {
        if (!isEnabled() || !running) return
        if (!fresh || inflight) {
            gateStreak = 0
            // small retry; analyzer will call us again soon anyway
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, pollBackoffMs)
            return
        }
        if (gateOk) {
            gateStreak++
            if (gateStreak >= requiredGateStreak) {
                gateStreak = 0
                onTrigger()
            }
        } else {
            gateStreak = 0
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, pollBackoffMs)
        }
    }
}
