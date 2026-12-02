package com.paxtv.hospitality.dishtv

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.File

class PromoExoPlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var webView: WebView
    private var channels: ArrayList<String> = arrayListOf()
    private var currentIndex: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        channels = intent.getStringArrayListExtra("channels") ?: arrayListOf()
        if (channels.isEmpty()) {
            setResult(RESULT_OK)
            finish()
            return
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        playerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(playerView)
        webView = WebView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webViewClient = WebViewClient()
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(webView)
        setContentView(root)

        val renderersFactory = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderersFactory).build().apply {
            playerView.player = this
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) {
                        playChannel(currentIndex + 1)
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    playChannel(currentIndex + 1)
                }
            })
        }

        playChannel(0)
    }

    private fun resolveUri(raw: String): Uri {
        val trimmed = raw.trim()
        if (trimmed.startsWith("udp://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("rtsp://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true)
        ) {
            return Uri.parse(trimmed)
        }
        if (trimmed.startsWith("/")) {
            return Uri.fromFile(File(trimmed))
        }
        val appFile = File("/sdcard/Android/data/com.paxtv.hospitality.dishtv/files/HotelVideos/$trimmed")
        if (appFile.exists()) return Uri.fromFile(appFile)
        return Uri.fromFile(File("/sdcard/HotelVideos/$trimmed"))
    }

    private fun extractYouTubeId(raw: String): String? {
        val regex = Regex("""(?:youtube\.com/(?:watch\?v=|embed/|shorts/)|youtu\.be/)([A-Za-z0-9_-]{11})""")
        return regex.find(raw)?.groupValues?.getOrNull(1)
    }

    private fun playChannel(index: Int) {
        if (index < 0) {
            currentIndex = 0
            return
        }
        if (index >= channels.size) {
            setResult(RESULT_OK)
            finish()
            return
        }
        currentIndex = index
        val raw = channels[index]
        val ytId = extractYouTubeId(raw)
        if (ytId != null) {
            player?.stop()
            playerView.visibility = View.GONE
            webView.visibility = View.VISIBLE
            val html = """
                <!DOCTYPE html>
                <html><body style="margin:0;padding:0;background:#000;overflow:hidden;">
                <iframe width="100%" height="100%" style="position:fixed;inset:0;width:100vw;height:100vh;border:0;"
                  src="https://www.youtube.com/embed/$ytId?autoplay=1&mute=0&controls=0&modestbranding=1&rel=0&playsinline=1"
                  allow="autoplay; encrypted-media; fullscreen" allowfullscreen></iframe>
                </body></html>
            """.trimIndent()
            webView.loadDataWithBaseURL("https://app.paxtvlauncher.com", html, "text/html", "utf-8", null)
            return
        }
        webView.visibility = View.GONE
        webView.loadUrl("about:blank")
        playerView.visibility = View.VISIBLE
        val trimmed = raw.trim()
        if (trimmed.startsWith("smb://", ignoreCase = true) || trimmed.startsWith("\\\\")) {
            val smbUrl = if (trimmed.startsWith("\\\\")) "smb:" + trimmed.replace("\\", "/") else trimmed
            val mediaSource = ProgressiveMediaSource.Factory(SmbDataSource.Factory())
                .createMediaSource(MediaItem.fromUri(Uri.parse(smbUrl)))
            player?.apply {
                setMediaSource(mediaSource)
                prepare()
                playWhenReady = true
            }
            return
        }
        val uri = resolveUri(raw)
        player?.apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = true
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                playChannel(currentIndex + 1)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                playChannel(currentIndex - 1)
                true
            }
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_HOME -> {
                setResult(RESULT_CANCELED)
                finish()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onDestroy() {
        webView.destroy()
        player?.release()
        player = null
        super.onDestroy()
    }
}
