package com.example.quincyedgepaced.util

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Per-frame structured trace for live and still flows.
 * Lightweight and analyzer-thread friendly.
 *
 * Supports two construction styles:
 *  (A) New flexible style:
 *      val ft = FrameTrace(stage = "live", frameHash = "abc123")
 *  (B) Back-compat style used elsewhere:
 *      val ft = FrameTrace(id = nanoTime, source = FrameTrace.Source.LIVE, inW, inH, rotationDeg)
 *
 * And both logging APIs:
 *  - Field-style (set prepNs/inferNs/etc., put(key,val), dump(ctx))
 *  - Method-style mark* calls + toJsonLine()/summary
 */
class FrameTrace(
    // New flexible style fields
    val ts: Long = System.currentTimeMillis(),
    var stage: String = "",              // "live" | "review" | etc.
    var frameHash: String? = null
) {

    // -------- Back-compat constructor & enums --------
    enum class Source { LIVE, STILL }

    constructor(
        id: Long,
        source: Source,
        inW: Int,
        inH: Int,
        rotationDeg: Int
    ) : this(ts = System.currentTimeMillis(), stage = when (source) {
        Source.LIVE -> "live"
        Source.STILL -> "review"
    }) {
        this.compatId = id
        this.compatSource = source
        this.inW = inW
        this.inH = inH
        this.rotationDeg = rotationDeg
    }

    // Back-compat fields (populated when using the legacy ctor)
    private var compatId: Long? = null
    private var compatSource: Source? = null
    var inW: Int? = null
        private set
    var inH: Int? = null
        private set
    var rotationDeg: Int? = null
        private set

    // Geometry after letterboxing into the model canvas (for still flows)
    var modelW: Int? = null
        private set
    var modelH: Int? = null
        private set
    var scale: Float? = null
        private set
    var padX: Int? = null
        private set
    var padY: Int? = null
        private set

    fun letterbox(modelW: Int, modelH: Int, scale: Float, padX: Int, padY: Int) {
        this.modelW = modelW
        this.modelH = modelH
        this.scale  = scale
        this.padX   = padX
        this.padY   = padY
    }

    // Timings (ns) — set directly or via mark*()
    var prepNs: Long? = null
    var inferNs: Long? = null
    var decodeNs: Long? = null
    var mapNs: Long? = null
    var overlayNs: Long? = null

    // Counts
    var detCount: Int? = null   // raw dets (decoder output)
    var kept: Int? = null       // kept after tracking/filtering

    // Arbitrary extras
    private val extra: MutableMap<String, Any?> = mutableMapOf()

    /** New-style kv setter */
    fun put(key: String, value: Any?): FrameTrace {
        extra[key] = value
        return this
    }

    // -------- Back-compat mark* API (used in ImageAnalyzer etc.) --------
    fun markPrep(ns: Long)          { this.prepNs    = ns }
    fun markInfer(ns: Long)         { this.inferNs   = ns }
    fun markDecode(ns: Long, raw: Int, kept: Int) {
        this.decodeNs = ns
        this.detCount = raw
        this.kept     = kept
    }
    fun markMap(ns: Long)           { this.mapNs     = ns }
    fun markOverlay(ns: Long)       { this.overlayNs = ns }

    // -------- Rendering helpers --------
    private fun nsToMs(ns: Long): Long = (ns / 1_000_000.0).roundToLong()
    private fun f2(x: Float) = String.format(Locale.US, "%.2f", x)

    /** Human-readable one-liner (back-compat) */
    val summary: String
        get() {
            val totalMs = listOfNotNull(prepNs, inferNs, decodeNs, mapNs, overlayNs).sumOf { nsToMs(it) }
            val src = compatSource?.name ?: stage.ifBlank { "n/a" }
            val modelStr = if (modelW != null && modelH != null) {
                val sc = scale?.let { f2(it) } ?: "?"
                " model=${modelW}x${modelH} scale=$sc pad=(${padX ?: "?"},${padY ?: "?"})"
            } else ""
            return buildString {
                append("Frame ")
                compatId?.let { append("id=").append(it).append(' ') }
                append("src=").append(src)
                inW?.let { w -> inH?.let { h -> append(" in=").append(w).append('x').append(h) } }
                rotationDeg?.let { r -> append(" rot=").append(r) }
                append(modelStr)
                detCount?.let { append(" raw=").append(it) }
                kept?.let { append(" kept=").append(it) }
                append(" ms")
                prepNs?.let    { append(" prep=").append(nsToMs(it)) }
                inferNs?.let   { append(" infer=").append(nsToMs(it)) }
                decodeNs?.let  { append(" decode=").append(nsToMs(it)) }
                mapNs?.let     { append(" map=").append(nsToMs(it)) }
                overlayNs?.let { append(" overlay=").append(nsToMs(it)) }
                append(" total=").append(totalMs)
            }
        }

    /** Back-compat function-style summary() */
    fun summary(): String = summary

    /** JSON string suitable for JSONL dumping (back-compat name). */
    fun toJsonLine(): String = toJson()

    /** New-style JSON builder (numbers remain numbers). */
    fun toJson(): String {
        val o = JSONObject()
        o.put("ts", ts)
        if (stage.isNotEmpty()) o.put("stage", stage)
        frameHash?.let { o.put("hash", it) }

        // Back-compat fields if present
        compatId?.let { o.put("id", it) }
        compatSource?.let { o.put("source", it.name.lowercase(Locale.US)) }
        inW?.let { o.put("in_w", it) }
        inH?.let { o.put("in_h", it) }
        rotationDeg?.let { o.put("rot_deg", it) }
        modelW?.let { o.put("model_w", it) }
        modelH?.let { o.put("model_h", it) }
        scale?.let  { o.put("scale", it) }
        padX?.let   { o.put("pad_x", it) }
        padY?.let   { o.put("pad_y", it) }

        // Timings (ms)
        prepNs?.let    { o.put("prep_ms",    nsToMs(it)) }
        inferNs?.let   { o.put("infer_ms",   nsToMs(it)) }
        decodeNs?.let  { o.put("decode_ms",  nsToMs(it)) }
        mapNs?.let     { o.put("map_ms",     nsToMs(it)) }
        overlayNs?.let { o.put("overlay_ms", nsToMs(it)) }

        // Counts
        detCount?.let { o.put("det_count", it) }
        kept?.let     { o.put("kept", it) }

        if (extra.isNotEmpty()) {
            val e = JSONObject()
            extra.forEach { (k, v) -> e.put(k, v) }
            o.put("extra", e)
        }
        return o.toString()
    }

    /** Append one JSONL row to files/frames.jsonl (guarded by DevFlags.DUMP_JSON). */
    fun dump(ctx: Context) {
        if (!DevFlags.DUMP_JSON) return
        JsonDump.append(ctx, "frames.jsonl", toJson())
    }
}
