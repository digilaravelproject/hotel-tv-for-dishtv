package com.paxtv.hospitality.dishtv

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class PromoExoPlayerActivity : Activity() {
    data class PromoChannel(
        val channelNo: String,
        val title: String,
        val description: String,
        val url: String,
        val localFallback: String
    )

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var webView: WebView
    private lateinit var bannerWebView: WebView
    private var channels: List<PromoChannel> = emptyList()
    private var currentIndex: Int = 0
    private var triedFallback: Boolean = false
    private var propertyName: String = ""
    private var logoUrl: String = ""
    private var bannerDisplaySeconds: Int = 5
    private var bannerPageLoaded: Boolean = false
    private var pendingBannerChannel: PromoChannel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        propertyName = intent.getStringExtra("propertyName") ?: ""
        logoUrl = intent.getStringExtra("logoUrl") ?: ""
        bannerDisplaySeconds = intent.getIntExtra("bannerDisplaySeconds", 5).let { if (it > 0) it else 5 }

        channels = parseChannels()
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

        bannerWebView = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    bannerPageLoaded = true
                    pendingBannerChannel?.let {
                        showBanner(it)
                        pendingBannerChannel = null
                    }
                }
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.BOTTOM
            )
        }
        root.addView(bannerWebView)
        bannerWebView.loadDataWithBaseURL(
            "https://app.paxtvlauncher.com",
            buildBannerHtml(),
            "text/html",
            "utf-8",
            null
        )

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

                override fun onRenderedFirstFrame() {
                    bannerWebView.postDelayed({
                        channels.getOrNull(currentIndex)?.let { showBanner(it) }
                    }, 350)
                }

                override fun onPlayerError(error: PlaybackException) {
                    val ch = channels.getOrNull(currentIndex)
                    if (ch != null && !triedFallback && ch.localFallback.isNotBlank()) {
                        triedFallback = true
                        playSource(ch.localFallback)
                    } else {
                        playChannel(currentIndex + 1)
                    }
                }
            })
        }

        playChannel(0)
    }

    private fun parseChannels(): List<PromoChannel> {
        val jsonStr = intent.getStringExtra("channelsJson")
        if (!jsonStr.isNullOrBlank()) {
            return try {
                val arr = JSONArray(jsonStr)
                val list = mutableListOf<PromoChannel>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url", "").trim()
                    val fallback = obj.optString("localFallback", "").trim()
                    if (url.isEmpty() && fallback.isEmpty()) continue
                    list.add(
                        PromoChannel(
                            channelNo = obj.optString("channelNo", "${i + 1}"),
                            title = obj.optString("title", ""),
                            description = obj.optString("description", ""),
                            url = url,
                            localFallback = fallback
                        )
                    )
                }
                list
            } catch (_: Exception) {
                emptyList()
            }
        }
        val legacy = intent.getStringArrayListExtra("channels") ?: arrayListOf()
        return legacy.mapIndexedNotNull { idx, raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) null
            else PromoChannel(
                channelNo = "${idx + 1}",
                title = "",
                description = "",
                url = trimmed,
                localFallback = ""
            )
        }
    }

    private fun buildBannerHtml(): String {
        val safeLogo = JSONObject.quote(logoUrl)
        val safeProperty = JSONObject.quote(propertyName)
        return """
            <!DOCTYPE html>
            <html>
            <head>
            <meta charset="utf-8" />
            <style>
              * { box-sizing: border-box; margin: 0; padding: 0; }
              html, body {
                width: 100%;
                height: 100%;
                background: transparent !important;
                overflow: hidden;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif;
              }
              .promo-banner {
                position: fixed;
                left: 48px;
                right: 48px;
                bottom: 40px;
                background: linear-gradient(135deg, rgba(16, 20, 28, 0.94), rgba(24, 30, 42, 0.90));
                border: 1px solid rgba(255, 255, 255, 0.14);
                border-radius: 16px;
                padding: 20px 28px;
                color: #ffffff;
                box-shadow: 0 18px 48px rgba(0, 0, 0, 0.55);
                backdrop-filter: blur(12px);
                transform: translateY(200%);
                transition: transform 0.42s cubic-bezier(0.22, 1, 0.36, 1);
              }
              .promo-banner.visible {
                transform: translateY(0);
              }
              .banner-header {
                display: flex;
                align-items: center;
                gap: 14px;
                margin-bottom: 10px;
              }
              .hotel-logo {
                height: 36px;
                max-width: 120px;
                object-fit: contain;
                border-radius: 6px;
                display: none;
              }
              .hotel-logo.has-src {
                display: block;
              }
              .channel-badge {
                background: rgba(229, 83, 61, 0.18);
                border: 1px solid rgba(229, 83, 61, 0.55);
                color: #ff7a66;
                font-size: 13px;
                font-weight: 700;
                letter-spacing: 0.04em;
                text-transform: uppercase;
                padding: 4px 12px;
                border-radius: 999px;
              }
              .property-name {
                font-size: 14px;
                font-weight: 600;
                color: rgba(255, 255, 255, 0.78);
                margin-left: auto;
                letter-spacing: 0.02em;
              }
              .channel-title {
                font-size: 26px;
                font-weight: 700;
                color: #ffffff;
                line-height: 1.25;
                margin-bottom: 6px;
              }
              .channel-desc {
                font-size: 15px;
                color: rgba(255, 255, 255, 0.76);
                line-height: 1.4;
                margin-bottom: 14px;
              }
              .progress-track {
                width: 100%;
                height: 4px;
                background: rgba(255, 255, 255, 0.14);
                border-radius: 999px;
                overflow: hidden;
              }
              .progress-fill {
                width: 100%;
                height: 100%;
                background: #e5533d;
                transform-origin: left center;
                transform: scaleX(0);
              }
            </style>
            </head>
            <body>
              <div id="promoBanner" class="promo-banner">
                <div class="banner-header">
                  <img id="hotelLogo" class="hotel-logo" alt="" />
                  <span id="channelBadge" class="channel-badge">Home Channel 1</span>
                  <span id="propertyName" class="property-name"></span>
                </div>
                <div id="channelTitle" class="channel-title"></div>
                <div id="channelDesc" class="channel-desc"></div>
                <div class="progress-track">
                  <div id="progressFill" class="progress-fill"></div>
                </div>
              </div>
              <script>
                (function() {
                  var logoUrl = $safeLogo;
                  var propName = $safeProperty;
                  var logoEl = document.getElementById('hotelLogo');
                  if (logoUrl) {
                    logoEl.src = logoUrl;
                    logoEl.classList.add('has-src');
                  }
                  document.getElementById('propertyName').textContent = propName || '';
                  var hideTimer = null;
                  window.showPromoBanner = function(channelNo, title, description, seconds) {
                    var banner = document.getElementById('promoBanner');
                    var badge = document.getElementById('channelBadge');
                    var titleEl = document.getElementById('channelTitle');
                    var descEl = document.getElementById('channelDesc');
                    var fill = document.getElementById('progressFill');
                    badge.textContent = 'Home Channel ' + (channelNo || '1');
                    titleEl.textContent = title || ('Home Channel ' + (channelNo || '1'));
                    descEl.textContent = description || '';
                    descEl.style.display = description ? 'block' : 'none';

                    if (hideTimer) clearTimeout(hideTimer);
                    banner.classList.add('visible');

                    var dur = (seconds && seconds > 0) ? seconds : 5;
                    fill.style.transition = 'none';
                    fill.style.transform = 'scaleX(0)';
                    void fill.offsetWidth;
                    fill.style.transition = 'transform 600s linear';
                    fill.style.transform = 'scaleX(1)';

                    hideTimer = setTimeout(function() {
                      banner.classList.remove('visible');
                    }, dur * 1000);
                  };
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun showBanner(ch: PromoChannel) {
        if (!bannerPageLoaded) {
            pendingBannerChannel = ch
            return
        }
        val js = "window.showPromoBanner(${JSONObject.quote(ch.channelNo)}, ${JSONObject.quote(ch.title)}, ${JSONObject.quote(ch.description)}, $bannerDisplaySeconds);"
        bannerWebView.evaluateJavascript(js, null)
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
            channels.getOrNull(0)?.let { showBanner(it) }
            return
        }
        if (index >= channels.size) {
            setResult(RESULT_OK)
            finish()
            return
        }
        currentIndex = index
        triedFallback = false
        val ch = channels[index]
        val source = if (ch.url.isNotBlank()) ch.url else ch.localFallback
        playSource(source)
    }

    private fun playSource(raw: String) {
        val ytId = extractYouTubeId(raw)
        if (ytId != null) {
            player?.stop()
            playerView.visibility = View.GONE
            webView.visibility = View.VISIBLE
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    bannerWebView.postDelayed({
                        channels.getOrNull(currentIndex)?.let { showBanner(it) }
                    }, 400)
                }
            }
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_CHANNEL_UP,
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    playChannel(currentIndex + 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_CHANNEL_DOWN,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    playChannel(currentIndex - 1)
                    return true
                }
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_HOME -> {
                    setResult(RESULT_CANCELED)
                    finish()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        bannerWebView.destroy()
        webView.destroy()
        player?.release()
        player = null
        super.onDestroy()
    }
}
