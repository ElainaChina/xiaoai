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
    private var modelUrl: String = ""
    private var fellBack = false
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
            // 页面和模型都走假域名 http://l2d.local，全部同源：
            // /app/… 从 APK 的 assets 里读，/m/<模型id>/… 从 filesDir 里读。
            // 这样 WebView 不会因为 file:// 的同源策略把贴图拦掉，也不用开 allowFileAccess。
            override fun shouldInterceptRequest(v: WebView?, req: android.webkit.WebResourceRequest?): WebResourceResponse? {
                val u = req?.url ?: return null
                if (u.host != "l2d.local") return null
                val path = u.path ?: return null
                return when {
                    path.startsWith("/app/") -> serveAsset(path.removePrefix("/app/"))
                    path.startsWith("/m/") -> serveModel(path.removePrefix("/m/"))
                    else -> null
                }
            }

            override fun onReceivedError(v: WebView?, r: android.webkit.WebResourceRequest?, e: android.webkit.WebResourceError?) {
                Log.w(TAG, "web error ${e?.description}")
                // 万一这台手机的 WebView 不拦主文档：退回 assets 直读，模型仍然走 l2d.local
                if (r?.isForMainFrame == true && !fellBack && modelUrl.isNotBlank()) {
                    fellBack = true
                    loadFallback()
                }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                val text = m.message()
                Log.i(TAG, "js: $text")
                if (text.startsWith("L2DSTAT")) { L2dDebug.line = text.removePrefix("L2DSTAT").trim() }
                if (text.startsWith("L2DWARN")) {
                    post { android.widget.Toast.makeText(context, text.removePrefix("L2DWARN").trim(), android.widget.Toast.LENGTH_LONG).show() }
                }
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
        modelUrl = "http://l2d.local/m/${m.id}/$rel"
        fellBack = false
        val url = "http://l2d.local/app/l2d/index.html?m=" + Uri.encode(modelUrl)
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

    private fun loadFallback() {
        val url = "file:///android_asset/l2d/index.html?m=" + Uri.encode(modelUrl)
        Log.i(TAG, "fallback $url")
        runCatching { web.loadUrl(url) }
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html"
        "js" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        else -> "application/octet-stream"
    }

    private fun resp(mime: String, len: Long, open: () -> java.io.InputStream): WebResourceResponse? = try {
        WebResourceResponse(mime, null, open()).apply {
            setResponseHeaders(
                mutableMapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "Cache-Control" to "no-cache",
                    // 不给长度时，部分 WebView 会把图片当成 0 字节，贴图就全黑了
                    "Content-Length" to (if (len > 0) len.toString() else ""),
                ).filterValues { it.isNotEmpty() },
            )
        }
    } catch (t: Throwable) { Log.w(TAG, "serve failed: ${t.message}"); null }

    private fun serveAsset(path: String): WebResourceResponse? {
        val name = path.substringAfterLast('/')
        val len = runCatching { context.assets.openFd(path).use { it.length } }.getOrDefault(-1L)
        return resp(mimeOf(name), len) { context.assets.open(path) }
    }

    private fun serveModel(path: String): WebResourceResponse? {
        val segs = path.trim('/').split('/')
        if (segs.size < 2) return null
        val f = java.io.File(java.io.File(context.filesDir, "l2d/" + segs.first()), segs.drop(1).joinToString("/"))
        if (!f.isFile) { Log.w(TAG, "miss ${f.absolutePath}"); return null }
        return resp(mimeOf(f.name), f.length()) { f.inputStream() }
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
