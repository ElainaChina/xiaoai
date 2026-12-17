package com.iris.localai.pet

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.util.Log
import android.view.Gravity
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Live2D 桌宠：一个透明 WebView，里面跑 pixi + Cubism 渲染的 [L2dModel]。
 *
 * 为什么用 WebView 而不是 NDK：Cubism 的 Core 是官方专有二进制，安卓侧只有两条正路——
 * 接 Native SDK（要编 C++），或者直接在 WebView 里用官方 Web Core。后者零编译风险、
 * 和 BOOTH 上那些模型完全兼容，也是 SodiumPet / whalegirl-pet 这些现成项目走的路。
 *
 * 交互不交给网页：拖动、贴边、双击开面板仍然由 [com.iris.localai.floating.FloatingService]
 * 处理，网页只负责画和「被点之后播个动作」。
 */
class L2dPlayer(context: Context) : FrameLayout(context), PetFace {

    private val web = WebView(context)
    private val error = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 10f
        setBackgroundColor(Color.argb(200, 150, 0, 40))
        gravity = Gravity.CENTER; visibility = GONE
    }

    private var model: L2dModel? = null
    private var sleeping = false
    private var paused = false

    override var onSay: ((String) -> Unit)? = null
    override var onRoam: (() -> Unit)? = null

    init {
        setBackgroundColor(Color.TRANSPARENT)
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(error, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))
        setup()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setup() = runCatching {
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            allowFileAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        web.setBackgroundColor(Color.TRANSPARENT)
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.overScrollMode = OVER_SCROLL_NEVER
        web.isClickable = false
        web.webViewClient = object : WebViewClient() {
            // 模型不走 file://（安卓新版 WebView 对 file 的 XHR 卡得很死），改成假域名：
            // 页面里请求 http://l2d.local/<模型id>/<相对路径>，这里直接把私有目录里的字节喂回去。
            override fun shouldInterceptRequest(v: WebView?, req: android.webkit.WebResourceRequest?): WebResourceResponse? {
                val u = req?.url ?: return null
                if (u.host != "l2d.local") return null
                val segs = u.path?.trim('/')?.split('/') ?: return null
                if (segs.size < 2) return null
                val id = segs.first()
                val rel = segs.drop(1).joinToString("/")
                val f = java.io.File(java.io.File(context.filesDir, "l2d/$id"), rel)
                if (!f.isFile) return null
                val mime = when (f.name.substringAfterLast('.', "").lowercase()) {
                    "json" -> "application/json"
                    "png" -> "image/png"
                    "jpg", "jpeg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "moc3", "mtn" -> "application/octet-stream"
                    "wav" -> "audio/wav"
                    "mp3" -> "audio/mpeg"
                    else -> "application/octet-stream"
                }
                return try {
                    WebResourceResponse(mime, "UTF-8", f.inputStream()).apply {
                        setResponseHeaders(mutableMapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"))
                    }
                } catch (t: Throwable) { Log.w(TAG, "serve ${f.name} failed: ${t.message}"); null }
            }

            override fun onReceivedError(v: WebView?, r: android.webkit.WebResourceRequest?, e: android.webkit.WebResourceError?) {
                Log.w(TAG, "web error ${e?.description}")
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                Log.i(TAG, "js: ${m.message()}")
                return true
            }
            override fun onReceivedTitle(v: WebView?, title: String?) {
                if (title != null && title.startsWith("ERR")) showError(title.removePrefix("ERR").trim())
            }
        }
    }.onFailure { Log.w(TAG, "webview init failed: ${it.message}") }

    /** 绑一个模型并开播。窗口大小由 WindowManager 的 LayoutParams 决定，这里只跟随。 */
    fun bind(m: L2dModel, sizePx: Int) {
        model = m
        layoutParams?.let { it.width = sizePx; it.height = sizePx }
        val rel = runCatching { m.entry.relativeTo(m.dir).path.replace('\\', '/') }.getOrDefault(m.entry.name)
        val url = "file:///android_asset/l2d/index.html?m=" + Uri.encode("http://l2d.local/${m.id}/$rel")
        Log.i(TAG, "load $url")
        web.loadUrl(url)
        if (sleeping) setSleeping(true)
    }

    override val isSleeping: Boolean get() = sleeping

    override fun stroke() { js("window.pet&&window.pet.tap()") }

    override fun tapped() { js("window.pet&&window.pet.tap()") }

    override fun setSleeping(on: Boolean) {
        sleeping = on
        js("window.pet&&window.pet.sleep($on)")
    }

    override fun setBusy(b: Boolean) {
        // 忙的时候头低一点，别再乱晃；模型自带的动作照常播
        js("window.pet&&window.pet.busy($b)")
    }

    override fun whisper() = Unit

    override fun setDragging(on: Boolean) = Unit

    override fun setRoaming(on: Boolean) = Unit

    override fun resume() {
        if (!paused) return
        paused = false
        runCatching { web.onResume() }
        js("window.pet&&window.pet.sleep(false)")
    }

    override fun pause() {
        paused = true
        runCatching { web.onPause() }
    }

    override fun failed() {
        // 智能体报错：抖一下就好，不打扰
        animate().translationX(0f).setDuration(1).withEndAction {
            animate().translationX(6f).setDuration(60).withEndAction { animate().translationX(0f).setDuration(60).start() }.start()
        }.start()
    }

    override fun release() {
        runCatching { web.stopLoading(); web.loadUrl("about:blank"); web.destroy() }
    }

    private fun js(code: String): Boolean = runCatching { web.evaluateJavascript(code, null); true }.getOrDefault(false)

    private fun showError(msg: String) {
        post {
            error.text = "Live2D 出错：$msg"
            error.visibility = VISIBLE
        }
    }

    companion object {
        private const val TAG = "L2dPlayer"
    }
}
