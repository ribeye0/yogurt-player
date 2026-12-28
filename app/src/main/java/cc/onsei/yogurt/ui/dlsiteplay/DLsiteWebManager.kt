package cc.onsei.yogurt.ui.dlsiteplay

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.widget.FrameLayout
import android.view.ViewGroup
import android.webkit.CookieManager
import android.content.pm.ApplicationInfo
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import cc.onsei.yogurt.dlsite.WorkIdParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val PLAY_URL = "https://play.dlsite.com/"

private val ALLOWED_HOSTS = setOf(
    "play.dlsite.com",
    "www.dlsite.com",
    "login.dlsite.com",
    "play.dl.dlsite.com",
)

private fun isAuthChallengeUrl(uri: Uri): Boolean {
    val host = uri.host ?: return false
    val path = uri.path ?: return false
    return (host == "www.google.com" && path.startsWith("/recaptcha/")) ||
            (host == "www.recaptcha.net" && path.startsWith("/recaptcha/")) ||
            (host == "challenges.cloudflare.com" && path.startsWith("/cdn-cgi/"))
}

private fun isAllowedNavigation(uri: Uri): Boolean {
    if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443)) return false
    val host = uri.host ?: return false
    return host in ALLOWED_HOSTS || isAuthChallengeUrl(uri)
}

private const val SPA_OBSERVER_JS = """
(function() {
    if (window.__yogurt_bridge_active) return;
    window.__yogurt_bridge_active = true;
    function detectSize() {
        try {
            var text = document.body ? document.body.innerText : "";
            var m = text.match(/(?:容量|サイズ|size|檔案大小)?\s*:?\s*(\d+(?:\.\d+)?\s*(?:GB|MB|KB))/i);
            return m ? m[1] : null;
        } catch(e) {
            return null;
        }
    }
    var previous;
    function notify() {
        try {
            if (window.YogurtBridge) {
                var size = detectSize();
                var message = JSON.stringify({url: location.href, title: document.title || '', size: size});
                if (previous !== message) window.YogurtBridge.postMessage(message);
                previous = message;
            }
        } catch(e) {}
    }
    var origPush = history.pushState;
    history.pushState = function() {
        origPush.apply(this, arguments);
        notify();
    };
    var origReplace = history.replaceState;
    history.replaceState = function() {
        origReplace.apply(this, arguments);
        notify();
    };
    window.addEventListener('popstate', notify);
    window.addEventListener('hashchange', notify);
    setInterval(notify, 700);
    notify();
})();
"""

internal fun isPlayOrigin(uri: Uri?) = uri != null && uri.scheme == "https" &&
    uri.host == "play.dlsite.com" && uri.userInfo == null && (uri.port == -1 || uri.port == 443)

internal fun playPageMessage(origin: Uri, mainFrame: Boolean, currentUrl: String?, message: String?): JSONObject? {
    if (!mainFrame || !isPlayOrigin(origin) || !isPlayOrigin(currentUrl?.let(Uri::parse))) return null
    if (message == null || message.length > 8192) return null
    val page = try { JSONObject(message) } catch (_: org.json.JSONException) { return null }
    return page.takeIf { it.optString("url") == currentUrl }
}

/**
 * Manages the retained DLsite Play WebView across Jetpack Compose tab switches.
 * Keeps web navigation, DOM state, login sessions, and audio players alive.
 * Provides APIs to stop/abort, reload, or destroy on demand.
 */
internal class DLsiteWebManager {
    private val handler = Handler(Looper.getMainLooper())
    private val idleCheck = Runnable { releaseIfIdle() }
    private var generation = 0L
    private val losses = MutableStateFlow(0L)
    val rendererLosses = losses.asStateFlow()
    private var pageUrl: String? = null
    internal var webViewInstance: WebView? = null
        private set

    fun attach(host: FrameLayout) {
        generation++
        handler.removeCallbacks(idleCheck)
        host.addView(getOrCreateWebView(host.context))
    }

    fun detach(host: FrameLayout) {
        val view = webViewInstance ?: return
        if (view.parent !== host) return
        host.removeView(view)
        scheduleIdleCheck()
    }

    private fun scheduleIdleCheck() {
        handler.removeCallbacks(idleCheck)
        handler.postDelayed(idleCheck, 5 * 60_000L)
    }

    // Never evict a visible tab. A delayed JS callback may arrive after a round trip
    // through the tab, even when the same WebView is detached again.
    fun releaseIfIdle() {
        val view = webViewInstance ?: return
        if (view.parent != null) return
        val check = ++generation
        scheduleIdleCheck()
        view.evaluateJavascript(
            """(!navigator.mediaSession || navigator.mediaSession.playbackState !== 'playing') &&
                !Array.from(document.querySelectorAll('audio, video')).some(m => !m.paused && !m.ended)"""
        ) { idle ->
            if (generation != check || view !== webViewInstance || view.parent != null) return@evaluateJavascript
            // Web Audio and cross-origin players may not have a media element in this DOM.
            if (idle == "true" && !view.context.getSystemService(AudioManager::class.java).isMusicActive) {
                destroy(view)
            }
        }
    }

    private val _currentWorkId = MutableStateFlow<String?>(null)
    val currentWorkId: StateFlow<String?> = _currentWorkId.asStateFlow()

    private val _currentTitle = MutableStateFlow<String?>(null)
    val currentTitle: StateFlow<String?> = _currentTitle.asStateFlow()

    private val _detectedSize = MutableStateFlow<String?>(null)
    val detectedSize: StateFlow<String?> = _detectedSize.asStateFlow()

    internal fun clearResourceCache(context: Context) {
        val current = webViewInstance
        if (current != null) current.clearCache(true)
        else WebView(context).apply { try { clearCache(true) } finally { destroy() } }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrCreateWebView(context: Context): WebView {
        if (webViewInstance == null) {
            webViewInstance = WebView(context.applicationContext).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    builtInZoomControls = false
                    displayZoomControls = false
                }

                WebView.setWebContentsDebuggingEnabled(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)

                val webView = this
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(webView, true)
                }

                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    WebViewCompat.addWebMessageListener(this, "YogurtBridge", setOf("https://play.dlsite.com")) {
                        view, message, origin, mainFrame, _ ->
                        if (view === webViewInstance && message.type == androidx.webkit.WebMessageCompat.TYPE_STRING) {
                            playPageMessage(origin, mainFrame, view.url, message.data)?.let { page ->
                                updatePage(view.url, page.optString("title"), page.optString("size").takeIf { !page.isNull("size") })
                            }
                        }
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (view === webViewInstance) {
                            val visible = view.parent != null
                            destroy(view)
                            if (visible) losses.value++
                        }
                        return true
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val uri = request?.url ?: return false
                        return !isAllowedNavigation(uri)
                    }

                    override fun onPageStarted(view: WebView?, url: String?, icon: android.graphics.Bitmap?) {
                        if (view !== webViewInstance) return
                        updatePage(url, null, null)
                        if (url != null && !isAllowedNavigation(Uri.parse(url))) view?.stopLoading()
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        if (view === webViewInstance) updatePage(url, view?.title, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (view !== webViewInstance || view?.url != url) return
                        updatePage(url, view?.title, null)
                        if (isPlayOrigin(url?.let(Uri::parse))) view?.evaluateJavascript(SPA_OBSERVER_JS, null)
                    }
                }

                loadUrl(PLAY_URL)
            }
        }

        val wv = webViewInstance!!
        (wv.parent as? ViewGroup)?.removeView(wv)
        return wv
    }

    private fun updatePage(url: String?, title: String?, size: String?) {
        val valid = isPlayOrigin(url?.let(Uri::parse))
        val previous = _currentWorkId.value
        _currentWorkId.value = if (valid) WorkIdParser.fromPlayUrl(url.orEmpty()) ?: WorkIdParser.findWorkId(title) else null
        _currentTitle.value = title?.take(512)?.takeIf { valid && _currentWorkId.value != null }
        if (size != null || !valid || previous != _currentWorkId.value || pageUrl != url) {
            _detectedSize.value = size?.take(32)?.takeIf { valid && _currentWorkId.value != null }
        }
        pageUrl = url
    }

    fun reload() {
        webViewInstance?.reload()
    }

    private fun isInsideWork(): Boolean {
        if (_currentWorkId.value != null) return true
        val url = webViewInstance?.url ?: return false
        return WorkIdParser.fromPlayUrl(url) != null
    }

    /**
     * Handles hierarchical back navigation within DLsite Play:
     * - If inside a work (playing audio or browsing subfolders):
     *   1. Closes any open full-screen player modal or dialog.
     *   2. Navigates up in directory breadcrumbs or parent folder.
     *   3. Triggers in-page header back button.
     *   4. Falls back to resetting to DLsite Play collection home.
     * - If at DLsite Play collection home:
     *   Invokes [onAtHome] so Yogurt returns to its local Library (作品庫).
     */
    fun handleBack(onAtHome: () -> Unit) {
        val wv = webViewInstance ?: run {
            onAtHome()
            return
        }

        if (!isInsideWork()) {
            // Already at DLsite Play collection home -> return to Yogurt Library
            onAtHome()
            return
        }

        // Inside a work: perform in-page sub-navigation first
        val js = """
            (function() {
                try {
                    // 1. Close player dialog/modal/sheet if visible
                    var playerClose = document.querySelector(
                        '[class*="player"] button[class*="close"], ' +
                        '[class*="Player"] button[class*="close"], ' +
                        '[class*="player"] [aria-label*="閉じる"], ' +
                        '[class*="player"] [aria-label*="close"], ' +
                        '[class*="player"] [class*="down"], ' +
                        '[class*="modal"] [class*="close"], ' +
                        '[role="dialog"] [class*="close"], ' +
                        '[role="dialog"] button[aria-label*="閉じる"]'
                    );
                    if (playerClose && (playerClose.offsetParent !== null || playerClose.getClientRects().length > 0)) {
                        playerClose.click();
                        return 'MODAL_CLOSED';
                    }

                    // 2. Directory breadcrumb (e.g. Work > Folder1 > Folder2)
                    var breadcrumbs = document.querySelectorAll(
                        '[class*="breadcrumb"] a, [class*="breadcrumb"] button, ' +
                        '[class*="Breadcrumb"] a, [class*="Breadcrumb"] button, ' +
                        'nav[aria-label*="breadcrumb"] a, nav[aria-label*="breadcrumb"] button'
                    );
                    if (breadcrumbs && breadcrumbs.length > 1) {
                        var parentCrumb = breadcrumbs[breadcrumbs.length - 2];
                        if (parentCrumb) {
                            parentCrumb.click();
                            return 'BREADCRUMB_PARENT';
                        }
                    }

                    // 3. Parent folder button in directory list
                    var parentFolder = document.querySelector(
                        '[class*="parent"], [class*="dir-up"], [class*="folder-up"], ' +
                        '[data-testid*="parent"], [data-testid*="dir-up"]'
                    );
                    if (parentFolder && (parentFolder.offsetParent !== null || parentFolder.getClientRects().length > 0)) {
                        parentFolder.click();
                        return 'PARENT_FOLDER';
                    }

                    // 4. In-page header back button
                    var headerBack = document.querySelector(
                        'header button[class*="back"], header [class*="back"], ' +
                        '[class*="header"] [class*="back"], [class*="Header"] [class*="Back"], ' +
                        '[class*="work-header"] button, [class*="WorkHeader"] button, ' +
                        '[aria-label*="戻る"], [aria-label*="back"]'
                    );
                    if (headerBack && (headerBack.offsetParent !== null || headerBack.getClientRects().length > 0)) {
                        headerBack.click();
                        return 'HEADER_BACK';
                    }

                    // 5. Fallback: web history back
                    if (window.history.length > 1) {
                        window.history.back();
                        return 'HISTORY_BACK';
                    }

                    return 'NONE';
                } catch(e) {
                    return 'ERROR: ' + e;
                }
            })();
        """.trimIndent()

        wv.evaluateJavascript(js) { result ->
            if (webViewInstance !== wv) return@evaluateJavascript
            val cleanResult = result?.replace("\"", "") ?: "NONE"
            if (cleanResult == "NONE" || cleanResult.startsWith("ERROR")) {
                // If nothing in-page handled it, reset to DLsite Play collection home
                wv.loadUrl(PLAY_URL)
                _currentWorkId.value = null
                _currentTitle.value = null
                _detectedSize.value = null
            }
        }
    }

    fun stopAndReset() {
        webViewInstance?.evaluateJavascript(
            """
            (function() {
                try {
                    document.querySelectorAll('audio, video').forEach(function(el) {
                        el.pause();
                        el.src = '';
                        el.load();
                    });
                } catch(e) {}
            })();
            """.trimIndent(),
            null
        )
        webViewInstance?.stopLoading()
        webViewInstance?.loadUrl(PLAY_URL)
        _currentWorkId.value = null
        _currentTitle.value = null
        _detectedSize.value = null
    }

    fun pauseMedia() {
        webViewInstance?.evaluateJavascript(
            "document.querySelectorAll('audio, video').forEach(el => el.pause());",
            null
        )
    }

    private fun destroy(view: WebView) {
        generation++
        handler.removeCallbacks(idleCheck)
        webViewInstance = null
        updatePage(null, null, null)
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }
}
