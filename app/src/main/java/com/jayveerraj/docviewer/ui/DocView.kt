package com.jayveerraj.docviewer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.jayveerraj.docviewer.DocContent
import com.jayveerraj.docviewer.DocFile
import com.jayveerraj.docviewer.MediaList
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

/**
 * Where to go in the document: a scroll [fraction] of a page, or the place in it named [fragment].
 * Each request is a new object, so asking for the same place twice still goes there.
 */
class DocLocation(val page: Int, val fraction: Float, val fragment: String? = null)

/**
 * Shows one generated page at a time. The page and its pictures are served on a made-up https
 * address; anything else gets an empty answer, so nothing is ever loaded from the internet.
 * JavaScript, file and content access are all off.
 */
@SuppressLint("ViewConstructor")
class DocView(context: Context, private val file: DocFile, private val content: DocContent) : WebView(context) {
    var onTap: () -> Unit = {}
    var onPosition: (page: Int, fraction: Float) -> Unit = { _, _ -> }
    /** How far down the page the middle of the screen is (0 to 1), to tell which slide is shown. */
    var onCenter: (Float) -> Unit = {}

    @Volatile
    private var css: String? = null
    private var shown: DocLocation? = null
    private var page = -1
    /** Where to scroll once the page has loaded. */
    private var pendingFraction: Float? = null
    /** Scrolls to this point again a few times while pictures change the page height. */
    private var restoreFraction: Float? = null
    private var restoreTries = 0
    private val restoreStep = object : Runnable {
        override fun run() {
            val fraction = restoreFraction ?: return
            val range = scrollRange()
            if (range > 0) scrollTo(scrollX, (range * fraction).roundToInt())
            if (++restoreTries < RESTORE_TRIES) {
                postDelayed(this, RESTORE_DELAY_MS)
            } else {
                restoreFraction = null
                reportPosition()
            }
        }
    }

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val type = hitTestResult.type
            if (type != WebView.HitTestResult.SRC_ANCHOR_TYPE && type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) onTap()
            return true
        }
    })

    init {
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            // Pinch zoom, without the on-screen zoom buttons. Wide sheets and slides start zoomed out to fit.
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().setAcceptCookie(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        isHorizontalScrollBarEnabled = false
        webViewClient = Client()
        setOnScrollChangeListener { _, _, _, _, _ -> if (restoreFraction == null) reportPosition() }
    }

    /** Applies the viewer's style sheet and text size, keeping the reading position. */
    fun setStyle(css: String, textZoom: Int, background: Int) {
        setBackgroundColor(background)
        if (css == this.css && textZoom == settings.textZoom) return
        val fraction = restoreFraction ?: currentFraction()
        val reload = this.css != null && css != this.css && page >= 0
        this.css = css
        settings.textZoom = textZoom
        if (page < 0) return
        if (reload) {
            pendingFraction = fraction
            reload()
        } else {
            restore(fraction)
        }
    }

    fun show(location: DocLocation) {
        if (location === shown || location.page !in content.pages.indices) return
        shown = location
        restoreFraction = null
        removeCallbacks(restoreStep)
        if (location.fragment != null && location.page == page) {
            // A jump inside the page that is already shown.
            pendingFraction = null
            loadUrl(pageUrl(page) + "#" + Uri.encode(location.fragment))
            return
        }
        page = location.page
        pendingFraction = location.fraction
        onPosition(page, location.fraction)
        loadUrl(pageUrl(page))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && restoreFraction != null) {
            // The reader took over scrolling.
            restoreFraction = null
            removeCallbacks(restoreStep)
        }
        taps.onTouchEvent(event)
        return super.onTouchEvent(event)
    }

    private fun scrollRange() = computeVerticalScrollRange() - height

    private fun currentFraction(): Float {
        val range = scrollRange()
        return if (range > 0) (scrollY.toFloat() / range).coerceIn(0f, 1f) else 0f
    }

    private fun reportPosition() {
        if (page < 0) return
        onPosition(page, currentFraction())
        val total = computeVerticalScrollRange()
        if (total > 0) onCenter(((scrollY + height / 2f) / total).coerceIn(0f, 1f))
    }

    private fun restore(fraction: Float) {
        removeCallbacks(restoreStep)
        restoreFraction = fraction
        restoreTries = 0
        post(restoreStep)
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
            serve(request.url) ?: empty()

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (!isDocUrl(url)) return true // Links to websites open nowhere.
            if (!request.isForMainFrame) return false
            // Only a jump to a place in the same page is allowed.
            return !(url.path == "/$PAGE_PATH$page" && url.fragment != null)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            pendingFraction?.let(::restore)
            pendingFraction = null
        }
    }

    private fun serve(url: Uri): WebResourceResponse? {
        if (!isDocUrl(url)) return null
        val path = url.path?.removePrefix("/") ?: return null
        return try {
            when {
                path == DocContent.VIEWER_CSS_PATH -> text("text/css", css.orEmpty())
                path.startsWith(PAGE_PATH) -> path.removePrefix(PAGE_PATH).toInt().takeIf { it in content.pages.indices }
                    ?.let { text("text/html", content.html(it)) }
                path.startsWith(MEDIA_PATH) -> {
                    val media = content.media.getOrNull(path.removePrefix(MEDIA_PATH).toInt()) ?: return null
                    val type = MediaList.mimeType(media) ?: return null
                    file.open(media)?.let { WebResourceResponse(type, null, it) }
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        private const val PAGE_PATH = "page/"
        private const val MEDIA_PATH = "media/"
        private const val RESTORE_TRIES = 6
        private const val RESTORE_DELAY_MS = 100L

        private fun isDocUrl(url: Uri) = url.scheme == "https" && url.host == DocContent.HOST

        private fun pageUrl(page: Int) = "https://${DocContent.HOST}/$PAGE_PATH$page"

        private fun text(type: String, text: String) = WebResourceResponse(type, "utf-8", ByteArrayInputStream(text.toByteArray()))

        private fun empty() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }
}
