package com.carlosrpg.cherry.quicksettings.agent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.channels.Channel

/**
 * A panel in the middle of the screen where the assistant lays out choices (places, songs, contacts) for the
 * driver to pick by touch or by voice. The model writes the choices as an HTML fragment; it is shown in a web
 * view with scripts and the network switched off, so the page can do nothing but be read and touched. A touch
 * on a `pick:` link lands in [picks]; the cross, a touch outside, or [hide] closes it. Main thread only.
 */
class OptionsPanel(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var web: WebView? = null

    /** The choice the driver touched, as the link named it. */
    val picks = Channel<String>(Channel.CONFLATED)
    val shown get() = view != null

    /** Throws when the car has no working web view. */
    @SuppressLint("ClickableViewAccessibility") // the outside touch only closes; the links inside are the web view's own
    fun show(title: String, html: String) {
        hide()
        while (picks.tryReceive().isSuccess) Unit // a touch on an earlier panel is no answer to this one
        val page = WebView(context).apply {
            settings.javaScriptEnabled = false
            settings.blockNetworkLoads = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            setBackgroundColor(Color.TRANSPARENT)
            webViewClient = object : WebViewClient() {
                // Every link ends here: a choice, the cross, or anything else the page may hold. None is followed.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val scheme = request.url.scheme
                    if (scheme == PICK) picks.trySend(request.url.schemeSpecificPart.orEmpty())
                    if (scheme == PICK || scheme == CLOSE) view.post { hide() }
                    return true
                }
            }
            loadDataWithBaseURL(null, page(title, html), "text/html", "utf-8", null)
        }
        val frame = FrameLayout(context).apply {
            background = GradientDrawable().apply { setColor(BACKGROUND); cornerRadius = 28 * resources.displayMetrics.density }
            clipToOutline = true
            addView(page)
            setOnTouchListener { _, event -> (event.action == MotionEvent.ACTION_OUTSIDE).also { if (it) hide() } }
        }
        val screen = wm.currentWindowMetrics.bounds
        val params = WindowManager.LayoutParams(
            minOf((screen.width() * 0.8f).toInt(), (MAX_WIDTH_DP * context.resources.displayMetrics.density).toInt()), (screen.height() * 0.7f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.5f
            this.title = "QuickSettings assistant choices"
        }
        wm.addView(frame, params)
        view = frame
        web = page
    }

    fun hide() {
        view?.let(wm::removeView)
        web?.destroy()
        view = null
        web = null
    }

    private companion object {
        const val PICK = "pick"
        const val CLOSE = "close"
        const val BACKGROUND = 0xFF0E121A.toInt()
        const val MAX_WIDTH_DP = 900

        /** The drawer's colours, and links as large tiles, so a bare list of links already looks and touches right. */
        fun page(title: String, html: String) = """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1"><style>
            body{margin:0;padding:20px 24px;background:transparent;color:#EEF2F7;font:20px sans-serif}
            header{display:flex;justify-content:space-between;align-items:center;margin-bottom:6px}
            h1{font-size:24px;margin:0}
            a{display:block;margin:12px 0;padding:18px 20px;border-radius:16px;background:#1C2433;color:#EEF2F7;text-decoration:none;font-size:22px;font-weight:600}
            a small,a span{display:block;margin-top:4px;font-size:16px;font-weight:400;color:#9AA6B6}
            header a{margin:0;padding:8px 18px}
            </style></head><body><header><h1>${TextUtils.htmlEncode(title)}</h1><a href="close:">&#10005;</a></header>$html</body></html>
        """.trimIndent()
    }
}
