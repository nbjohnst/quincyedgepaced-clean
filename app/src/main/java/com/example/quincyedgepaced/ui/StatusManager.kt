package com.example.quincyedgepaced.ui

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Centralized status helper.
 *
 * Features:
 *  - set(text) still works (INFO)
 *  - typed helpers: success(), warn(), error(), progress()
 *  - optional analyzing(sharp, bright, ok) formatter
 *  - debounces duplicate messages & auto-clears non-sticky ones
 *  - lightweight color styling (no Material dependency)
 */
class StatusManager(private val pill: TextView) {

    enum class Kind { INFO, SUCCESS, WARNING, ERROR, PROGRESS }

    data class Message(
        val text: String,
        val kind: Kind = Kind.INFO,
        /** If true, message stays until replaced */
        val sticky: Boolean = false,
        /** Auto-clear delay for non-sticky messages */
        val durationMs: Long = defaultDuration(kind)
    )

    private val main = Handler(Looper.getMainLooper())
    private var lastText: String? = null
    private var lastKind: Kind? = null
    private var clearRunnable: Runnable? = null

    // --- Public API (simple) ---
    fun set(text: String) = post(Message(text, Kind.INFO))
    fun success(text: String) = post(Message(text, Kind.SUCCESS))
    fun warn(text: String) = post(Message(text, Kind.WARNING))
    fun error(text: String) = post(Message(text, Kind.ERROR))
    /** Shows a non-clearing 'in progress' state until replaced. */
    fun progress(text: String) = post(Message(text, Kind.PROGRESS, sticky = true, durationMs = 0))

    /**
     * Convenience: formats the analyzer line:
     * "Analyzing… Q=12.3 Y=183 ✓" (or no check if !ok)
     */
    fun analyzing(sharp: Double?, bright: Double?, ok: Boolean) {
        val q = if (sharp != null) String.format("Q=%.1f", sharp) else "Q=—"
        val y = if (bright != null) "Y=${bright.roundToInt()}" else "Y=—"
        val check = if (ok) " ✓" else ""
        progress("Analyzing… $q  $y$check")
    }

    // --- Core posting ---
    fun post(msg: Message) {
        // suppress identical consecutive messages
        if (msg.text == lastText && msg.kind == lastKind) return

        lastText = msg.text
        lastKind = msg.kind

        main.post {
            pill.text = msg.text
            applyStyle(msg.kind)

            // manage auto-clear
            clearRunnable?.let { main.removeCallbacks(it) }
            if (!msg.sticky && msg.durationMs > 0) {
                clearRunnable = Runnable { clear() }.also {
                    main.postDelayed(it, msg.durationMs)
                }
            }
        }
    }

    fun clear() {
        lastText = null
        lastKind = null
        pill.text = ""
        // lighten background back to neutral
        pill.setBackgroundColor(NEUTRAL_BG)
        pill.setTextColor(NEUTRAL_FG)
    }

    // --- Styling ---
    private fun applyStyle(kind: Kind) {
        when (kind) {
            Kind.INFO -> {
                pill.setBackgroundColor(INFO_BG)
                pill.setTextColor(INFO_FG)
            }
            Kind.SUCCESS -> {
                pill.setBackgroundColor(SUCCESS_BG)
                pill.setTextColor(SUCCESS_FG)
            }
            Kind.WARNING -> {
                pill.setBackgroundColor(WARN_BG)
                pill.setTextColor(WARN_FG)
            }
            Kind.ERROR -> {
                pill.setBackgroundColor(ERROR_BG)
                pill.setTextColor(ERROR_FG)
            }
            Kind.PROGRESS -> {
                pill.setBackgroundColor(PROGRESS_BG)
                pill.setTextColor(PROGRESS_FG)
            }
        }
    }

    companion object {
        private fun defaultDuration(kind: Kind): Long = when (kind) {
            Kind.INFO     -> 1500
            Kind.SUCCESS  -> 1500
            Kind.WARNING  -> 2000
            Kind.ERROR    -> 2500
            Kind.PROGRESS -> 0L
        }

        // simple readable palette (no material dependency)
        private val NEUTRAL_BG   = Color.parseColor("#1F2A33") // dark slate
        private val NEUTRAL_FG   = Color.WHITE

        private val INFO_BG      = Color.parseColor("#264653")
        private val INFO_FG      = Color.WHITE

        private val SUCCESS_BG   = Color.parseColor("#2A9D8F")
        private val SUCCESS_FG   = Color.WHITE

        private val WARN_BG      = Color.parseColor("#E9C46A")
        private val WARN_FG      = Color.parseColor("#2B2B2B")

        private val ERROR_BG     = Color.parseColor("#E76F51")
        private val ERROR_FG     = Color.WHITE

        private val PROGRESS_BG  = Color.parseColor("#3D5A80")
        private val PROGRESS_FG  = Color.WHITE
    }
}
