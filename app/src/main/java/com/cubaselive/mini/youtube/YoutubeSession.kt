package com.cubaselive.mini.youtube

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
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
            loadWithOverviewMode = true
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
                _ui.update { it.copy(loading = true, error = null) }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                _ui.update { it.copy(loading = false, ready = true, canGoBack = view.canGoBack()) }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                _ui.update { it.copy(canGoBack = view.canGoBack()) }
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

            override fun onShowCustomView(view: android.view.View?, callback: WebChromeClient.CustomViewCallback?) {
                callback?.onCustomViewHidden()
            }
        }
        web = view
        view.loadUrl(HOME_URL)
        return view
    }

    companion object {
        const val HOME_URL = "https://m.youtube.com/"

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
