package pt.fullsix.btcwhale.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Fetch a page through a hidden WebView — the Android equivalent of the Node
 * app's "fall back to curl" trick: Cloudflare (e.g. in front of Farside)
 * rejects plain HTTP-stack TLS fingerprints but lets a real Chrome stack
 * through. The WebView uses the system Chromium network stack, so it passes.
 */
object WebFetcher {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchHtml(
        ctx: Context,
        url: String,
        timeoutMs: Long = 75_000,
        readyMarker: String = "<table",
    ): String = withContext(Dispatchers.Main) {
        withTimeout(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val wv = WebView(ctx.applicationContext)
                // The WebView is never attached to a window, so View.postDelayed
                // runnables would sit in the pre-attach queue forever — use a
                // main-looper Handler for scheduling instead.
                val handler = Handler(Looper.getMainLooper())
                wv.settings.javaScriptEnabled = true
                // Cloudflare challenges need storage for their clearance cookie.
                wv.settings.domStorageEnabled = true
                var finished = false

                fun finish(html: String?, err: Exception?) {
                    if (finished) return
                    finished = true
                    runCatching { wv.stopLoading(); wv.destroy() }
                    if (html != null) cont.resume(html)
                    else cont.resumeWithException(err ?: Exception("WebView fetch failed: $url"))
                }

                // Poll the DOM until the marker shows up (gives any interstitial time to clear).
                var polls = 0
                fun poll() {
                    if (finished) return
                    wv.evaluateJavascript("document.documentElement.outerHTML") { v ->
                        val html = runCatching { JSONTokener(v).nextValue() as? String }.getOrNull()
                        if (polls % 4 == 0) {
                            android.util.Log.d(
                                "WebFetcher",
                                "poll #$polls len=${html?.length ?: -1} head=${html?.take(160)?.replace('\n', ' ')}"
                            )
                        }
                        when {
                            html != null && html.contains(readyMarker) -> finish(html, null)
                            polls++ < 40 -> handler.postDelayed({ poll() }, 1500)
                            else -> finish(null, Exception("page never produced '$readyMarker': $url"))
                        }
                    }
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, u: String) {
                        android.util.Log.d("WebFetcher", "onPageFinished: $u")
                        handler.postDelayed({ poll() }, 500)
                    }

                    override fun onReceivedHttpError(
                        view: WebView,
                        req: WebResourceRequest,
                        response: android.webkit.WebResourceResponse,
                    ) {
                        if (req.isForMainFrame) {
                            android.util.Log.d("WebFetcher", "main frame HTTP ${response.statusCode}: ${req.url}")
                        }
                    }

                    override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                        if (req.isForMainFrame) finish(null, Exception("WebView error ${error.errorCode}: $url"))
                    }
                }
                cont.invokeOnCancellation { runCatching { wv.stopLoading(); wv.destroy() } }
                wv.loadUrl(url)
            }
        }
    }
}
