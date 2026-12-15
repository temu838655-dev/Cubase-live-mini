package com.cubaselive.mini.youtube

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.cubaselive.mini.data.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class YoutubeUi(
    val loading: Boolean = true,
    val error: String? = null,
    val canGoBack: Boolean = false,
    /** True once the first page has finished loading, so the skeleton shows only on the first visit. */
    val ready: Boolean = false,
    /** True on a video page: the player can shrink to 16:9. False while browsing or searching. */
    val watching: Boolean = false,
    /** Id of the video on screen, or null while browsing. A change means a different song. */
    val videoId: String? = null,
)

/**
 * Owns the one WebView that shows YouTube. It lives as long as the process so the video keeps
 * playing while the user opens Settings or the app goes to picture-in-picture; the UI only
 * attaches and detaches it. Main thread only.
 */
class YoutubeSession(private val app: Application) {
    private val _ui = MutableStateFlow(YoutubeUi())
    val ui: StateFlow<YoutubeUi> = _ui.asStateFlow()

    private var host: MutableContextWrapper? = null
    private var web: WebView? = null
    private var pendingUrl: String? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var guardJob: Job? = null
    private var guardedId: String? = null

    private val _fullscreen = MutableStateFlow<View?>(null)

    /** The page's own full-screen video surface, or null. The UI shows it above everything else. */
    val fullscreen: StateFlow<View?> = _fullscreen.asStateFlow()
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    /** Returns the WebView, detached from any previous parent, bound to [context] for dialogs. */
    fun attach(context: Context): WebView {
        val view = web ?: create()
        host?.setBaseContext(context)
        val parent = view.parent as? ViewGroup
        if (parent != null) {
            // Moving the page between layouts (small window, big player, picture-in-picture) must not leave it paused.
            view.evaluateJavascript("window.__clSwapAt = Date.now();", null)
            parent.removeView(view)
        }
        view.onResume()
        view.postDelayed({ view.evaluateJavascript(RESUME_JS, null) }, RESUME_DELAY_MS)
        view.postDelayed({ view.evaluateJavascript(RESUME_JS, null) }, RESUME_DELAY_MS * 3)
        return view
    }

    /** Drops the reference to the Activity so it can be collected. */
    fun detach() {
        host?.setBaseContext(app)
    }

    /**
     * Presses YouTube's own full-screen button with a real touch (a script alone is refused without a
     * user gesture). Calls [onFailed] when the button is not on screen, e.g. no video is open yet.
     */
    fun enterFullscreen(onFailed: () -> Unit) {
        val view = web
        if (view == null) {
            onFailed()
            return
        }
        view.evaluateJavascript(FULLSCREEN_BUTTON_JS) { result ->
            val point = parsePoint(result)
            if (point == null) {
                onFailed()
            } else {
                val density = view.resources.displayMetrics.density
                tap(view, point.first * density, point.second * density)
            }
        }
    }

    fun exitFullscreen() {
        val callback = fullscreenCallback
        fullscreenCallback = null
        _fullscreen.value = null
        callback?.onCustomViewHidden()
    }

    /** What the page's video element is doing, as reported by [PROBE_JS]. */
    private class Playback(
        val hasVideo: Boolean,
        val paused: Boolean,
        val seconds: Float,
        val ready: Int,
        val started: Boolean,
        val visibility: String,
        val viewport: String,
        val button: Pair<Float, Float>?,
    ) {
        fun describe(): String =
            "video=$hasVideo paused=$paused t=$seconds ready=$ready started=$started visibility=$visibility viewport=$viewport"

        companion object {
            fun parse(raw: String?): Playback? {
                val parts = raw?.trim('"')?.split('|') ?: return null
                if (parts.size < 8) return null
                val point = parts[7].split(',')
                val button = if (point.size == 2) {
                    val px = point[0].toFloatOrNull()
                    val py = point[1].toFloatOrNull()
                    if (px != null && py != null) px to py else null
                } else {
                    null
                }
                return Playback(
                    hasVideo = parts[0] == "1",
                    paused = parts[1] == "1",
                    seconds = parts[2].toFloatOrNull() ?: 0f,
                    ready = parts[3].toIntOrNull() ?: 0,
                    started = parts[4] == "1",
                    visibility = parts[5],
                    viewport = parts[6],
                    button = button,
                )
            }
        }
    }

    private suspend fun readPlayback(view: WebView): Playback? = suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(PROBE_JS) { raw -> if (cont.isActive) cont.resumeWith(Result.success(Playback.parse(raw))) }
    }

    /**
     * A new video must start by itself, in the small player as well as in full screen. The page often
     * waits for a touch first; this tries the video element, then YouTube's own play button, then a real tap.
     * It stops for good once the video has played, so it never fights the singer's own pause button.
     */
    private fun startPlaybackGuard(videoId: String?) {
        guardJob?.cancel()
        if (videoId == null) return
        web?.evaluateJavascript("window.__clStarted = 0; window.__clAutoPaused = 0;", null)
        guardJob = scope.launch {
            var taps = 0
            for (attempt in 1..GUARD_ATTEMPTS) {
                delay(GUARD_INTERVAL_MS)
                val view = web ?: return@launch
                val state = readPlayback(view)
                if (state == null) continue
                if (attempt == 1 || attempt % 4 == 0 || state.started) {
                    AppLog.i(TAG, "video $videoId, check $attempt: ${state.describe()}")
                }
                if (state.started && !state.paused) return@launch
                if (state.started) return@launch
                if (!state.hasVideo) continue
                val point = state.button
                if (attempt <= 2 || point == null || taps >= GUARD_MAX_TAPS) {
                    view.evaluateJavascript(PLAY_JS, null)
                } else {
                    taps++
                    val density = view.resources.displayMetrics.density
                    AppLog.i(TAG, "video $videoId did not start, tapping the player ($taps)")
                    tap(view, point.first * density, point.second * density)
                }
            }
            AppLog.w(TAG, "video $videoId did not start after $GUARD_ATTEMPTS checks")
        }
    }

    private fun tap(view: WebView, x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        val pressed = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0)
        val released = MotionEvent.obtain(down, down + 60, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(pressed)
        view.dispatchTouchEvent(released)
        pressed.recycle()
        released.recycle()
    }

    private fun parsePoint(raw: String?): Pair<Float, Float>? {
        val text = raw?.trim('"') ?: return null
        val parts = text.split(',')
        if (parts.size != 2) return null
        val x = parts[0].toFloatOrNull() ?: return null
        val y = parts[1].toFloatOrNull() ?: return null
        return x to y
    }

    fun goBack() {
        web?.takeIf { it.canGoBack() }?.goBack()
    }

    fun home() = open(HOME_URL)

    fun reload() {
        val view = web ?: return
        _ui.update { it.copy(loading = true, error = null) }
        if (view.url.isNullOrBlank()) view.loadUrl(HOME_URL) else view.reload()
    }

    /** Opens a pasted link. Returns false when it is not a YouTube address. */
    fun openPasted(text: String): Boolean {
        val url = normalize(text) ?: return false
        open(url)
        return true
    }

    private fun open(url: String) {
        val view = web
        if (view == null) {
            pendingUrl = url
            return
        }
        _ui.update { it.copy(loading = true, error = null) }
        view.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(): WebView {
        val wrapper = MutableContextWrapper(app)
        host = wrapper
        val view = WebView(wrapper)
        view.setBackgroundColor(Color.BLACK)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                view.evaluateJavascript(PAGE_JS, null)
                _ui.update { it.copy(loading = true, error = null) }
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                view.evaluateJavascript(PAGE_JS, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(PAGE_JS, null)
                _ui.update {
                    it.copy(
                        loading = false,
                        ready = true,
                        canGoBack = view.canGoBack(),
                        watching = isWatchUrl(url),
                        videoId = videoIdOf(url),
                    )
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                val id = videoIdOf(url)
                _ui.update { it.copy(canGoBack = view.canGoBack(), watching = isWatchUrl(url), videoId = id) }
                if (id != guardedId) {
                    guardedId = id
                    startPlaybackGuard(id)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    _ui.update { it.copy(loading = false, error = error.description?.toString() ?: "Lỗi mạng") }
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                return scheme != "http" && scheme != "https"
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap? = null

            override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
                if (view == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                fullscreenCallback = callback
                _fullscreen.value = view
            }

            override fun onHideCustomView() {
                fullscreenCallback = null
                _fullscreen.value = null
            }
        }
        web = view
        val first = pendingUrl ?: HOME_URL
        pendingUrl = null
        view.loadUrl(first)
        return view
    }

    companion object {
        const val HOME_URL = "https://m.youtube.com/"
        private const val TAG = "YouTube"
        private const val GUARD_ATTEMPTS = 14
        private const val GUARD_INTERVAL_MS = 1000L
        private const val GUARD_MAX_TAPS = 3
        private const val RESUME_DELAY_MS = 600L

        /**
         * Runs inside the page before its own scripts.
         * 1. Reports that VP9 and AV1 cannot be decoded, so YouTube serves H.264. Most phones have a hardware
         *    H.264 decoder but decode VP9 / AV1 on the CPU, which is what makes video stutter.
         * 2. Keeps the page "visible", so YouTube does not pause the video when the player is moved, shrunk
         *    or put in picture-in-picture.
         * 3. Remembers whether the video has played and whether a move paused it.
         */
        private const val PAGE_JS = """
            (function () {
              if (window.__clH264) return;
              window.__clH264 = 1;
              var bad = /(vp0?9|av0?1)/i;
              try {
                var ms = window.MediaSource || window.WebKitMediaSource;
                if (ms && ms.isTypeSupported) {
                  var orig = ms.isTypeSupported.bind(ms);
                  ms.isTypeSupported = function (t) { return bad.test(String(t)) ? false : orig(t); };
                }
                var proto = HTMLMediaElement.prototype;
                var can = proto.canPlayType;
                proto.canPlayType = function (t) { return bad.test(String(t)) ? '' : can.call(this, t); };
                var mc = navigator.mediaCapabilities;
                if (mc && mc.decodingInfo) {
                  var info = mc.decodingInfo.bind(mc);
                  mc.decodingInfo = function (cfg) {
                    var t = cfg && cfg.video && cfg.video.contentType;
                    if (t && bad.test(String(t))) {
                      return Promise.resolve({ supported: false, smooth: false, powerEfficient: false });
                    }
                    return info(cfg);
                  };
                }
              } catch (e) {}
              try {
                var hide = function (name, value) {
                  try { Object.defineProperty(document, name, { configurable: true, get: function () { return value; } }); } catch (e) {}
                };
                hide('hidden', false);
                hide('webkitHidden', false);
                hide('visibilityState', 'visible');
                hide('webkitVisibilityState', 'visible');
                var stop = function (e) { e.stopImmediatePropagation(); };
                document.addEventListener('visibilitychange', stop, true);
                document.addEventListener('webkitvisibilitychange', stop, true);
              } catch (e) {}
              try {
                document.addEventListener('playing', function (e) {
                  if (e.target && e.target.tagName === 'VIDEO') { window.__clStarted = 1; window.__clAutoPaused = 0; }
                }, true);
                document.addEventListener('pause', function (e) {
                  if (e.target && e.target.tagName === 'VIDEO' && window.__clSwapAt && Date.now() - window.__clSwapAt < 3000) {
                    window.__clAutoPaused = 1;
                  }
                }, true);
              } catch (e) {}
            })();
        """

        /** Reports the video as "has|paused|seconds|readyState|started|visibility|viewport|button x,y". */
        private const val PROBE_JS = """
            (function () {
              var v = document.querySelector('video');
              var vis = document.visibilityState;
              var view = innerWidth + 'x' + innerHeight;
              if (!v) return '0|1|0|0|0|' + vis + '|' + view + '|none';
              var btn = 'none';
              var sels = ['.ytp-large-play-button', 'button.player-control-play-pause-icon', '.ytp-play-button',
                'button[aria-label^="Play" i]', 'button[aria-label^="Phát" i]'];
              for (var i = 0; i < sels.length; i++) {
                var el = document.querySelector(sels[i]);
                if (!el) continue;
                var r = el.getBoundingClientRect();
                if (r.width > 4 && r.height > 4 && r.bottom > 0 && r.right > 0) {
                  btn = (r.left + r.width / 2) + ',' + (r.top + r.height / 2);
                  break;
                }
              }
              if (btn === 'none') {
                var vr = v.getBoundingClientRect();
                if (vr.width > 20 && vr.height > 20) btn = (vr.left + vr.width / 2) + ',' + (vr.top + vr.height / 2);
              }
              var started = (window.__clStarted || v.currentTime > 0.5) ? 1 : 0;
              return '1|' + (v.paused ? 1 : 0) + '|' + v.currentTime.toFixed(1) + '|' + v.readyState + '|' + started + '|' +
                vis + '|' + view + '|' + btn;
            })();
        """

        private const val PLAY_JS = """
            (function () {
              var v = document.querySelector('video');
              if (!v || !v.paused) return 'idle';
              var p = v.play();
              if (p && p.catch) p.catch(function () {});
              var b = document.querySelector('.ytp-large-play-button');
              if (b && v.paused) b.click();
              return 'play';
            })();
        """

        /** After the player was moved: plays again only if the move itself paused it. */
        private const val RESUME_JS = """
            (function () {
              if (!window.__clAutoPaused) return 'ok';
              var v = document.querySelector('video');
              if (v && v.paused) {
                var p = v.play();
                if (p && p.catch) p.catch(function () {});
              }
              window.__clAutoPaused = 0;
              return 'resumed';
            })();
        """

        /** Finds YouTube's full-screen button and returns its centre as "x,y" in CSS pixels, or "none". */
        private const val FULLSCREEN_BUTTON_JS = """
            (function () {
              var selectors = ['button.fullscreen-icon', '.fullscreen-icon', '.ytp-fullscreen-button',
                'button[aria-label*="ull screen" i]', 'button[aria-label*="oàn màn hình" i]'];
              for (var i = 0; i < selectors.length; i++) {
                var el = document.querySelector(selectors[i]);
                if (!el) continue;
                var r = el.getBoundingClientRect();
                if (r.width > 4 && r.height > 4 && r.bottom > 0 && r.right > 0) {
                  return (r.left + r.width / 2) + ',' + (r.top + r.height / 2);
                }
              }
              return 'none';
            })();
        """

        /** True for a video page (watch, shorts or a youtu.be link), false for home, search and channels. */
        fun isWatchUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
            val host = uri.host?.lowercase() ?: return false
            val path = uri.path.orEmpty()
            return host == "youtu.be" || path == "/watch" || path.startsWith("/shorts/")
        }

        /** The video id of a watch, shorts or youtu.be link, or null for any other page. */
        fun videoIdOf(url: String?): String? {
            if (!isWatchUrl(url)) return null
            val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return null
            val path = uri.path.orEmpty()
            val id = when {
                uri.host?.lowercase() == "youtu.be" -> path.removePrefix("/")
                path.startsWith("/shorts/") -> path.removePrefix("/shorts/")
                else -> uri.getQueryParameter("v").orEmpty()
            }
            return id.substringBefore('/').takeIf { it.isNotBlank() }
        }

        private val hosts = setOf("youtube.com", "m.youtube.com", "www.youtube.com", "music.youtube.com", "youtu.be")

        /** Accepts a youtube.com / youtu.be link (with or without scheme) and returns a loadable URL. */
        fun normalize(raw: String): String? {
            val text = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
            if (text.isEmpty() || text.contains(' ')) return null
            val withScheme = if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
            val uri = runCatching { android.net.Uri.parse(withScheme) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (host !in hosts) return null
            val secure = uri.buildUpon().scheme("https").build()
            return if (host == "www.youtube.com" || host == "youtube.com") {
                secure.buildUpon().authority("m.youtube.com").build().toString()
            } else {
                secure.toString()
            }
        }
    }
}
