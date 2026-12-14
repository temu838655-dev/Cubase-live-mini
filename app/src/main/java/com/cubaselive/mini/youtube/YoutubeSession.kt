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

    private val _fullscreen = MutableStateFlow<View?>(null)

    /** The page's own full-screen video surface, or null. The UI shows it above everything else. */
    val fullscreen: StateFlow<View?> = _fullscreen.asStateFlow()
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    /** Returns the WebView, detached from any previous parent, bound to [context] for dialogs. */
    fun attach(context: Context): WebView {
        val view = web ?: create()
        host?.setBaseContext(context)
        (view.parent as? ViewGroup)?.removeView(view)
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
        val view = web ?: return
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
                view.evaluateJavascript(H264_ONLY_JS, null)
                _ui.update { it.copy(loading = true, error = null) }
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                view.evaluateJavascript(H264_ONLY_JS, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(H264_ONLY_JS, null)
                _ui.update {
                    it.copy(loading = false, ready = true, canGoBack = view.canGoBack(), watching = isWatchUrl(url))
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                _ui.update { it.copy(canGoBack = view.canGoBack(), watching = isWatchUrl(url)) }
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
        view.loadUrl(HOME_URL)
        return view
    }

    companion object {
        const val HOME_URL = "https://m.youtube.com/"

        /**
         * Makes the page report that it cannot decode VP9 or AV1, so YouTube serves H.264. Most phones have a
         * hardware H.264 decoder but decode VP9 / AV1 on the CPU, which is what makes video stutter.
         */
        private const val H264_ONLY_JS = """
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
