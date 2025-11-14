package com.example.quincyedgepaced.review

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.quincyedgepaced.R
import com.example.quincyedgepaced.ui.OverlayView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.ui.StyledPlayerView

class VideoReviewActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null

    private lateinit var playerView: StyledPlayerView
    private lateinit var overlay: OverlayView
    private lateinit var btnPick: Button
    private lateinit var txtStatus: TextView

    private val pickVideo = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) loadVideo(uri) else txtStatus.text = "No video selected."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_video_review)

        playerView = findViewById(R.id.player_view)
        overlay    = findViewById(R.id.overlayViewReview)
        btnPick    = findViewById(R.id.btnPickVideo)
        txtStatus  = findViewById(R.id.txtVideoStatus)

        btnPick.setOnClickListener { pickVideo.launch("video/*") }

        // Keep overlay visible so you can test drawing immediately.
        overlay.visibility = View.VISIBLE
        overlay.setItems(emptyList())
    }

    private fun ensurePlayer() {
        if (player == null) {
            player = ExoPlayer.Builder(this).build()
            playerView.player = player
        }
    }

    private fun loadVideo(uri: Uri) {
        ensurePlayer()
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(uri))
        p.prepare()
        p.playWhenReady = true
        txtStatus.text = "Playing: ${uri.lastPathSegment ?: uri}"

        // Clear any old boxes for a clean start
        overlay.setItems(emptyList())
    }

    override fun onStart() {
        super.onStart()
        ensurePlayer()
    }

    override fun onStop() {
        super.onStop()
        playerView.player = null
        player?.release()
        player = null
    }
}
